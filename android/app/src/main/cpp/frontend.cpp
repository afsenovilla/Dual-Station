// Dual-Station - minimal libretro host for Android (GLES3 + AAudio), linked against the SwanStation core.
// SPDX-License-Identifier: GPL-3.0-or-later
#include "compositor.h"

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <aaudio/AAudio.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <libretro.h>

#include <algorithm>
#include <atomic>
#include <iterator>
#include <chrono>
#include <condition_variable>
#include <cstdarg>
#include <cstring>
#include <fstream>
#include <map>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#define LOG_TAG "DualStation"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

void InstallNativeCrashHandler(const char* path);
extern "C" void dualstation_set_stereo(int enabled, int swap_eyes, float separation, float intensity, float convergence,
                                       int sprite_depth);

namespace {

// ------------------------------------------------------------------------------------------------
// State shared with Java (guarded by g_mutex unless atomic)
// ------------------------------------------------------------------------------------------------
std::mutex g_mutex;
std::string g_system_dir, g_save_dir;
std::map<std::string, std::string> g_option_overrides; // set from Java
std::map<std::string, std::string> g_option_defaults;  // registered by the core
std::atomic<bool> g_options_dirty{false};

std::atomic<uint32_t> g_buttons[2];
std::atomic<int16_t> g_axes[2][4]; // LX LY RX RY

std::atomic<int> g_output_mode{static_cast<int>(OutputMode::SBSStereo)};
std::atomic<bool> g_widescreen{false};

struct Stereo
{
  bool enabled = true;
  bool swap = false;
  float sep = 3.0f, k = 1.0f, conv = 1000.0f;
  bool sprite_depth = true;
} g_stereo_cfg;

// ------------------------------------------------------------------------------------------------
// Emulation thread
// ------------------------------------------------------------------------------------------------
enum class Cmd
{
  None,
  SaveState,
  LoadState,
  Reset,
};

std::thread g_thread;
std::atomic<bool> g_running{false};
std::atomic<bool> g_paused{false};
std::atomic<bool> g_game_loaded{false};
std::atomic<float> g_fps{0.0f};
std::condition_variable g_cv;
std::string g_game_path;
bool g_load_result = false;
bool g_load_done = false;

// Pending surface change
ANativeWindow* g_pending_window = nullptr;
bool g_window_changed = false;

Cmd g_cmd = Cmd::None;
std::string g_cmd_path;

// EGL
EGLDisplay g_egl_dpy = EGL_NO_DISPLAY;
EGLContext g_egl_ctx = EGL_NO_CONTEXT;
EGLConfig g_egl_cfg = nullptr;
EGLSurface g_egl_surf = EGL_NO_SURFACE;
EGLSurface g_egl_pbuf = EGL_NO_SURFACE;
ANativeWindow* g_window = nullptr;
int g_surf_w = 0, g_surf_h = 0;

// libretro HW render
retro_hw_render_callback g_hw{};
bool g_hw_requested = false;
GLuint g_fbo = 0, g_fbo_tex = 0, g_fbo_depth = 0;
int g_fbo_w = 0, g_fbo_h = 0;
GLuint g_sw_tex = 0;
int g_sw_tex_w = 0, g_sw_tex_h = 0;
retro_pixel_format g_pixfmt = RETRO_PIXEL_FORMAT_0RGB1555;
retro_system_av_info g_av{};

int g_frame_w = 0, g_frame_h = 0;
bool g_frame_is_hw = false;
bool g_frame_ready = false;

Compositor g_comp;

// ------------------------------------------------------------------------------------------------
// Audio: lock-protected ring buffer drained by an AAudio callback
// ------------------------------------------------------------------------------------------------
std::mutex g_audio_mutex;
std::vector<int16_t> g_audio_ring(48000 * 2);
size_t g_audio_r = 0, g_audio_w = 0, g_audio_fill = 0;
AAudioStream* g_audio_stream = nullptr;
int g_audio_rate = 44100;
std::atomic<bool> g_audio_restart{false};

// Called by AAudio on its own thread when the stream dies (typically AAUDIO_ERROR_DISCONNECTED when the HDMI
// mode changes, e.g. the 50 Hz switch for PAL games, or the audio device changes). The stream can't be
// reopened from this callback: the emulation thread does it.
void AudioErrorCallback(AAudioStream*, void*, aaudio_result_t error)
{
  LOGE("AAudio stream error: %s (%d), reopening", AAudio_convertResultToText(error), error);
  g_audio_restart = true;
}

aaudio_data_callback_result_t AudioCallback(AAudioStream*, void*, void* audio_data, int32_t num_frames)
{
  int16_t* out = static_cast<int16_t*>(audio_data);
  const size_t want = static_cast<size_t>(num_frames) * 2;
  std::lock_guard<std::mutex> lk(g_audio_mutex);
  size_t i = 0;
  for (; i < want && g_audio_fill > 0; i++)
  {
    out[i] = g_audio_ring[g_audio_r];
    g_audio_r = (g_audio_r + 1) % g_audio_ring.size();
    g_audio_fill--;
  }
  for (; i < want; i++)
    out[i] = 0;
  return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

bool AudioOpenWith(int sample_rate, bool low_latency)
{
  AAudioStreamBuilder* b = nullptr;
  aaudio_result_t r = AAudio_createStreamBuilder(&b);
  if (r != AAUDIO_OK)
  {
    LOGE("AAudio_createStreamBuilder: %s", AAudio_convertResultToText(r));
    return false;
  }
  AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_I16);
  AAudioStreamBuilder_setChannelCount(b, 2);
  AAudioStreamBuilder_setSampleRate(b, sample_rate); // shared mode: AAudio resamples to the device rate
  AAudioStreamBuilder_setSharingMode(b, AAUDIO_SHARING_MODE_SHARED);
  if (low_latency)
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
  AAudioStreamBuilder_setDataCallback(b, AudioCallback, nullptr);
  AAudioStreamBuilder_setErrorCallback(b, AudioErrorCallback, nullptr);
  r = AAudioStreamBuilder_openStream(b, &g_audio_stream);
  AAudioStreamBuilder_delete(b);
  if (r != AAUDIO_OK)
  {
    LOGE("AAudio openStream (%d Hz, low_latency=%d): %s", sample_rate, low_latency, AAudio_convertResultToText(r));
    g_audio_stream = nullptr;
    return false;
  }
  r = AAudioStream_requestStart(g_audio_stream);
  LOGI("AAudio stream: %d Hz requested, %d Hz actual, %d ch, burst %d, start=%s", sample_rate,
       AAudioStream_getSampleRate(g_audio_stream), AAudioStream_getChannelCount(g_audio_stream),
       AAudioStream_getFramesPerBurst(g_audio_stream), AAudio_convertResultToText(r));
  return r == AAUDIO_OK;
}

void AudioOpen(int sample_rate)
{
  g_audio_rate = sample_rate;
  g_audio_restart = false;
  if (!AudioOpenWith(sample_rate, true))
  {
    if (g_audio_stream)
    {
      AAudioStream_close(g_audio_stream);
      g_audio_stream = nullptr;
    }
    AudioOpenWith(sample_rate, false);
  }
}

void AudioClose()
{
  if (g_audio_stream)
  {
    AAudioStream_requestStop(g_audio_stream);
    AAudioStream_close(g_audio_stream);
    g_audio_stream = nullptr;
  }
}

size_t PushAudio(const int16_t* data, size_t frames)
{
  std::lock_guard<std::mutex> lk(g_audio_mutex);
  const size_t n = frames * 2;
  for (size_t i = 0; i < n; i++)
  {
    if (g_audio_fill == g_audio_ring.size())
      break; // overflow: drop
    g_audio_ring[g_audio_w] = data[i];
    g_audio_w = (g_audio_w + 1) % g_audio_ring.size();
    g_audio_fill++;
  }
  return frames;
}

// ------------------------------------------------------------------------------------------------
// libretro callbacks
// ------------------------------------------------------------------------------------------------
void LogCb(enum retro_log_level level, const char* fmt, ...)
{
  va_list ap;
  va_start(ap, fmt);
  const int prio = level >= RETRO_LOG_ERROR ? ANDROID_LOG_ERROR :
                   level == RETRO_LOG_WARN  ? ANDROID_LOG_WARN :
                   level == RETRO_LOG_INFO  ? ANDROID_LOG_INFO :
                                              ANDROID_LOG_DEBUG;
  __android_log_vprint(prio, "SwanStation", fmt, ap);
  va_end(ap);
}

uintptr_t HwGetFramebuffer() { return g_fbo; }
retro_proc_address_t HwGetProc(const char* sym) { return reinterpret_cast<retro_proc_address_t>(eglGetProcAddress(sym)); }

void RegisterVariables(const retro_variable* vars)
{
  for (; vars && vars->key; vars++)
  {
    // "Description; first|second|third" -> default "first"
    std::string v = vars->value ? vars->value : "";
    size_t semi = v.find("; ");
    std::string list = semi == std::string::npos ? v : v.substr(semi + 2);
    size_t bar = list.find('|');
    g_option_defaults[vars->key] = bar == std::string::npos ? list : list.substr(0, bar);
  }
}

std::string g_var_value; // storage for GET_VARIABLE answers

bool EnvCb(unsigned cmd, void* data)
{
  switch (cmd)
  {
    case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
      static_cast<retro_log_callback*>(data)->log = LogCb;
      return true;
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
      *static_cast<const char**>(data) = g_system_dir.c_str();
      return true;
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
    case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY:
      *static_cast<const char**>(data) = g_save_dir.c_str();
      return true;
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
      g_pixfmt = *static_cast<retro_pixel_format*>(data);
      return true;
    case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER:
      *static_cast<unsigned*>(data) = RETRO_HW_CONTEXT_OPENGLES3;
      return true;
    case RETRO_ENVIRONMENT_SET_HW_RENDER:
    {
      retro_hw_render_callback* cb = static_cast<retro_hw_render_callback*>(data);
      if (cb->context_type != RETRO_HW_CONTEXT_OPENGLES3 &&
          !(cb->context_type == RETRO_HW_CONTEXT_OPENGLES_VERSION && cb->version_major >= 3))
        return false;
      cb->get_current_framebuffer = HwGetFramebuffer;
      cb->get_proc_address = HwGetProc;
      g_hw = *cb;
      g_hw_requested = true;
      return true;
    }
    case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
      *static_cast<unsigned*>(data) = 0; // legacy SET_VARIABLES is enough for us
      return true;
    case RETRO_ENVIRONMENT_SET_VARIABLES:
    {
      std::lock_guard<std::mutex> lk(g_mutex);
      RegisterVariables(static_cast<const retro_variable*>(data));
      return true;
    }
    case RETRO_ENVIRONMENT_GET_VARIABLE:
    {
      retro_variable* var = static_cast<retro_variable*>(data);
      std::lock_guard<std::mutex> lk(g_mutex);
      auto it = g_option_overrides.find(var->key);
      if (it != g_option_overrides.end())
        g_var_value = it->second;
      else
      {
        auto d = g_option_defaults.find(var->key);
        if (d == g_option_defaults.end())
        {
          var->value = nullptr;
          return false;
        }
        g_var_value = d->second;
      }
      var->value = g_var_value.c_str();
      return true;
    }
    case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
      *static_cast<bool*>(data) = g_options_dirty.exchange(false);
      return true;
    case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
      return true;
    case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:
      g_av = *static_cast<retro_system_av_info*>(data);
      return true;
    case RETRO_ENVIRONMENT_SET_GEOMETRY:
      g_av.geometry = *static_cast<retro_game_geometry*>(data);
      return true;
    case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE:
      *static_cast<int*>(data) = 3;
      return true;
    case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
    case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
    case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO:
    case RETRO_ENVIRONMENT_SET_MESSAGE:
      return true;
    case RETRO_ENVIRONMENT_GET_MESSAGE_INTERFACE_VERSION:
      *static_cast<unsigned*>(data) = 0;
      return true;
    default:
      return false;
  }
}

void VideoCb(const void* data, unsigned width, unsigned height, size_t pitch)
{
  if (!data)
    return; // dupe: keep previous frame
  g_frame_w = static_cast<int>(width);
  g_frame_h = static_cast<int>(height);
  g_frame_ready = true;
  if (data == RETRO_HW_FRAME_BUFFER_VALID)
  {
    g_frame_is_hw = true;
    return;
  }

  // Software frame (software renderer fallback).
  g_frame_is_hw = false;
  if (!g_sw_tex)
    glGenTextures(1, &g_sw_tex);
  glBindTexture(GL_TEXTURE_2D, g_sw_tex);
  if (g_sw_tex_w < static_cast<int>(width) || g_sw_tex_h < static_cast<int>(height))
  {
    g_sw_tex_w = 1024;
    g_sw_tex_h = 512;
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, g_sw_tex_w, g_sw_tex_h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
  }
  // Convert to RGBA8 and flip to bottom-left origin.
  static std::vector<uint32_t> buf;
  buf.resize(width * height);
  for (unsigned y = 0; y < height; y++)
  {
    const uint8_t* row = static_cast<const uint8_t*>(data) + pitch * y;
    uint32_t* dst = &buf[(height - 1 - y) * width];
    for (unsigned x = 0; x < width; x++)
    {
      uint32_t r, g, b;
      if (g_pixfmt == RETRO_PIXEL_FORMAT_XRGB8888)
      {
        const uint32_t p = reinterpret_cast<const uint32_t*>(row)[x];
        r = (p >> 16) & 0xff; g = (p >> 8) & 0xff; b = p & 0xff;
      }
      else if (g_pixfmt == RETRO_PIXEL_FORMAT_RGB565)
      {
        const uint16_t p = reinterpret_cast<const uint16_t*>(row)[x];
        r = ((p >> 11) & 31) << 3; g = ((p >> 5) & 63) << 2; b = (p & 31) << 3;
      }
      else
      {
        const uint16_t p = reinterpret_cast<const uint16_t*>(row)[x];
        r = ((p >> 10) & 31) << 3; g = ((p >> 5) & 31) << 3; b = (p & 31) << 3;
      }
      dst[x] = 0xff000000u | (b << 16) | (g << 8) | r;
    }
  }
  glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, buf.data());
}

void AudioSampleCb(int16_t l, int16_t r)
{
  int16_t s[2] = {l, r};
  PushAudio(s, 1);
}
size_t AudioBatchCb(const int16_t* data, size_t frames) { return PushAudio(data, frames); }

void InputPollCb() {}

int16_t InputStateCb(unsigned port, unsigned device, unsigned index, unsigned id)
{
  if (port > 1)
    return 0;
  if ((device & RETRO_DEVICE_MASK) == RETRO_DEVICE_JOYPAD)
  {
    const uint32_t b = g_buttons[port].load();
    if (id == RETRO_DEVICE_ID_JOYPAD_MASK)
      return static_cast<int16_t>(b & 0xffff);
    return (b >> id) & 1;
  }
  if ((device & RETRO_DEVICE_MASK) == RETRO_DEVICE_ANALOG && index < 2 && id < 2)
    return g_axes[port][index * 2 + id].load();
  return 0;
}

// ------------------------------------------------------------------------------------------------
// EGL / FBO
// ------------------------------------------------------------------------------------------------
bool EglInit()
{
  g_egl_dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
  if (g_egl_dpy == EGL_NO_DISPLAY || !eglInitialize(g_egl_dpy, nullptr, nullptr))
    return false;
  const EGLint attrs[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
                          EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_DEPTH_SIZE, 0, EGL_NONE};
  EGLint n = 0;
  if (!eglChooseConfig(g_egl_dpy, attrs, &g_egl_cfg, 1, &n) || n < 1)
    return false;
  const EGLint ctx_attrs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
  g_egl_ctx = eglCreateContext(g_egl_dpy, g_egl_cfg, EGL_NO_CONTEXT, ctx_attrs);
  if (g_egl_ctx == EGL_NO_CONTEXT)
    return false;
  const EGLint pb_attrs[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
  g_egl_pbuf = eglCreatePbufferSurface(g_egl_dpy, g_egl_cfg, pb_attrs);
  return eglMakeCurrent(g_egl_dpy, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
}

void EglSetWindow(ANativeWindow* win)
{
  eglMakeCurrent(g_egl_dpy, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
  if (g_egl_surf != EGL_NO_SURFACE)
  {
    eglDestroySurface(g_egl_dpy, g_egl_surf);
    g_egl_surf = EGL_NO_SURFACE;
  }
  if (g_window)
    ANativeWindow_release(g_window);
  g_window = win;
  if (!win)
    return;
  g_egl_surf = eglCreateWindowSurface(g_egl_dpy, g_egl_cfg, win, nullptr);
  if (g_egl_surf == EGL_NO_SURFACE)
  {
    LOGE("eglCreateWindowSurface failed: 0x%x", eglGetError());
    return;
  }
  eglMakeCurrent(g_egl_dpy, g_egl_surf, g_egl_surf, g_egl_ctx);
  eglSwapInterval(g_egl_dpy, 1);
  eglQuerySurface(g_egl_dpy, g_egl_surf, EGL_WIDTH, &g_surf_w);
  eglQuerySurface(g_egl_dpy, g_egl_surf, EGL_HEIGHT, &g_surf_h);
  LOGI("Output surface %dx%d", g_surf_w, g_surf_h);
}

void EglShutdown()
{
  if (g_egl_dpy == EGL_NO_DISPLAY)
    return;
  eglMakeCurrent(g_egl_dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
  if (g_egl_surf != EGL_NO_SURFACE)
    eglDestroySurface(g_egl_dpy, g_egl_surf);
  if (g_egl_pbuf != EGL_NO_SURFACE)
    eglDestroySurface(g_egl_dpy, g_egl_pbuf);
  if (g_egl_ctx != EGL_NO_CONTEXT)
    eglDestroyContext(g_egl_dpy, g_egl_ctx);
  eglTerminate(g_egl_dpy);
  if (g_window)
    ANativeWindow_release(g_window);
  g_window = nullptr;
  g_egl_surf = g_egl_pbuf = EGL_NO_SURFACE;
  g_egl_ctx = EGL_NO_CONTEXT;
  g_egl_dpy = EGL_NO_DISPLAY;
}

void EnsureFbo()
{
  GLint max_tex = 4096;
  glGetIntegerv(GL_MAX_TEXTURE_SIZE, &max_tex);
  const int want_w = std::min<int>(std::max<unsigned>(g_av.geometry.max_width, 2048), max_tex);
  const int want_h = std::min<int>(std::max<unsigned>(g_av.geometry.max_height, 1024), max_tex);
  if (g_fbo && want_w <= g_fbo_w && want_h <= g_fbo_h)
    return;
  if (g_fbo)
  {
    glDeleteFramebuffers(1, &g_fbo);
    glDeleteTextures(1, &g_fbo_tex);
    if (g_fbo_depth)
      glDeleteRenderbuffers(1, &g_fbo_depth);
    g_fbo_depth = 0;
  }
  g_fbo_w = want_w;
  g_fbo_h = want_h;
  glGenTextures(1, &g_fbo_tex);
  glBindTexture(GL_TEXTURE_2D, g_fbo_tex);
  glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, g_fbo_w, g_fbo_h);
  glGenFramebuffers(1, &g_fbo);
  glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
  glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, g_fbo_tex, 0);
  if (g_hw.depth)
  {
    glGenRenderbuffers(1, &g_fbo_depth);
    glBindRenderbuffer(GL_RENDERBUFFER, g_fbo_depth);
    glRenderbufferStorage(GL_RENDERBUFFER, g_hw.stencil ? GL_DEPTH24_STENCIL8 : GL_DEPTH_COMPONENT24, g_fbo_w, g_fbo_h);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, g_hw.stencil ? GL_DEPTH_STENCIL_ATTACHMENT : GL_DEPTH_ATTACHMENT,
                              GL_RENDERBUFFER, g_fbo_depth);
  }
  glBindFramebuffer(GL_FRAMEBUFFER, 0);
  LOGI("Core FBO %dx%d", g_fbo_w, g_fbo_h);
}

void ApplyStereo()
{
  Stereo s;
  {
    std::lock_guard<std::mutex> lk(g_mutex);
    s = g_stereo_cfg;
  }
  const bool core_stereo = s.enabled && g_output_mode.load() == static_cast<int>(OutputMode::SBSStereo);
  dualstation_set_stereo(core_stereo, s.swap, s.sep, s.k, s.conv, s.sprite_depth);
}

void Present()
{
  if (g_egl_surf == EGL_NO_SURFACE)
    return;
  const OutputMode mode = static_cast<OutputMode>(g_output_mode.load());
  const bool stereo_frame = g_frame_is_hw && mode == OutputMode::SBSStereo;
  const float aspect = g_widescreen.load() ? (16.0f / 9.0f) : (4.0f / 3.0f);
  if (g_frame_ready)
  {
    if (g_frame_is_hw)
      g_comp.Draw(g_fbo_tex, g_fbo_w, g_fbo_h, g_frame_w, g_frame_h, stereo_frame, mode, aspect, g_surf_w, g_surf_h);
    else
      g_comp.Draw(g_sw_tex, g_sw_tex_w, g_sw_tex_h, g_frame_w, g_frame_h, false, mode, aspect, g_surf_w, g_surf_h);
  }
  else
  {
    g_comp.Draw(0, 0, 0, 0, 0, false, mode, aspect, g_surf_w, g_surf_h);
  }
  eglSwapBuffers(g_egl_dpy, g_egl_surf);
}

bool WriteFile(const std::string& path, const void* data, size_t size)
{
  std::ofstream f(path, std::ios::binary);
  f.write(static_cast<const char*>(data), static_cast<std::streamsize>(size));
  return f.good();
}

void HandleCommand(Cmd cmd, const std::string& path)
{
  switch (cmd)
  {
    case Cmd::SaveState:
    {
      std::vector<uint8_t> buf(retro_serialize_size());
      if (!buf.empty() && retro_serialize(buf.data(), buf.size()))
        WriteFile(path, buf.data(), buf.size());
      break;
    }
    case Cmd::LoadState:
    {
      std::ifstream f(path, std::ios::binary);
      std::vector<uint8_t> buf((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
      if (!buf.empty())
        retro_unserialize(buf.data(), buf.size());
      break;
    }
    case Cmd::Reset:
      retro_reset();
      break;
    default:
      break;
  }
}

void EmuThread()
{
  if (!EglInit())
  {
    LOGE("EGL init failed");
    std::lock_guard<std::mutex> lk(g_mutex);
    g_load_result = false;
    g_load_done = true;
    g_cv.notify_all();
    return;
  }
  g_comp.Init();

  retro_set_environment(EnvCb);
  retro_set_video_refresh(VideoCb);
  retro_set_audio_sample(AudioSampleCb);
  retro_set_audio_sample_batch(AudioBatchCb);
  retro_set_input_poll(InputPollCb);
  retro_set_input_state(InputStateCb);
  retro_init();

  retro_game_info gi{};
  gi.path = g_game_path.c_str();
  bool ok = retro_load_game(&gi);
  if (ok)
  {
    retro_get_system_av_info(&g_av);
    EnsureFbo();
    if (g_hw_requested && g_hw.context_reset)
      g_hw.context_reset();
    // DualShock in both ports.
    retro_set_controller_port_device(0, RETRO_DEVICE_SUBCLASS(RETRO_DEVICE_ANALOG, 0));
    retro_set_controller_port_device(1, RETRO_DEVICE_SUBCLASS(RETRO_DEVICE_ANALOG, 0));
    AudioOpen(static_cast<int>(g_av.timing.sample_rate > 0 ? g_av.timing.sample_rate : 44100));
  }
  {
    std::lock_guard<std::mutex> lk(g_mutex);
    g_load_result = ok;
    g_load_done = true;
  }
  g_cv.notify_all();

  using clock = std::chrono::steady_clock;
  auto next = clock::now();
  auto fps_t0 = clock::now();
  int fps_frames = 0;

  while (ok && g_running.load())
  {
    Cmd cmd = Cmd::None;
    std::string cmd_path;
    {
      std::lock_guard<std::mutex> lk(g_mutex);
      if (g_window_changed)
      {
        EglSetWindow(g_pending_window);
        g_pending_window = nullptr;
        g_window_changed = false;
      }
      cmd = g_cmd;
      cmd_path = g_cmd_path;
      g_cmd = Cmd::None;
    }
    if (cmd != Cmd::None)
      HandleCommand(cmd, cmd_path);

    // Audio stream died (HDMI mode switch, device change): reopen it, at most every 500 ms.
    static auto last_audio_try = std::chrono::steady_clock::time_point{};
    if ((g_audio_restart.load() || (g_audio_stream && AAudioStream_getState(g_audio_stream) == AAUDIO_STREAM_STATE_DISCONNECTED)) &&
        std::chrono::steady_clock::now() - last_audio_try > std::chrono::milliseconds(500))
    {
      last_audio_try = std::chrono::steady_clock::now();
      AudioClose();
      AudioOpen(g_audio_rate);
    }

    ApplyStereo();

    const double fps = g_av.timing.fps > 1.0 ? g_av.timing.fps : 60.0;
    const auto frame_dur = std::chrono::duration_cast<clock::duration>(std::chrono::duration<double>(1.0 / fps));

    if (!g_paused.load())
    {
      // Run as many core frames as the wall clock asks for (max 2, to recover from hiccups).
      int runs = 0;
      while (clock::now() >= next && runs < 2)
      {
        EnsureFbo();
        retro_run();
        next += frame_dur;
        runs++;
        fps_frames++;
      }
      if (clock::now() > next + frame_dur * 4)
        next = clock::now();
    }
    else
    {
      next = clock::now();
    }

    if (g_egl_surf != EGL_NO_SURFACE)
      Present(); // vsync-paced swap
    else
      std::this_thread::sleep_for(std::chrono::milliseconds(5));

    const auto now = clock::now();
    if (now - fps_t0 >= std::chrono::seconds(1))
    {
      g_fps = fps_frames / std::chrono::duration<float>(now - fps_t0).count();
      fps_frames = 0;
      fps_t0 = now;
    }
  }

  AudioClose();
  if (ok)
  {
    if (g_hw_requested && g_hw.context_destroy)
      g_hw.context_destroy();
    retro_unload_game();
  }
  retro_deinit();
  g_comp.Shutdown();
  EglShutdown();
  g_hw_requested = false;
  g_fbo = g_fbo_tex = g_fbo_depth = g_sw_tex = 0;
  g_fbo_w = g_fbo_h = g_sw_tex_w = g_sw_tex_h = 0;
  g_frame_ready = false;
  g_game_loaded = false;
}

std::string JStr(JNIEnv* env, jstring s)
{
  if (!s)
    return {};
  const char* c = env->GetStringUTFChars(s, nullptr);
  std::string r(c);
  env->ReleaseStringUTFChars(s, c);
  return r;
}

} // namespace

// ------------------------------------------------------------------------------------------------
// JNI
// ------------------------------------------------------------------------------------------------
#define JNI(name) Java_com_dualstation_NativeLib_##name

extern "C" {

JNIEXPORT void JNICALL JNI(installCrashHandler)(JNIEnv* env, jclass, jstring path)
{
  InstallNativeCrashHandler(JStr(env, path).c_str());
}

JNIEXPORT void JNICALL JNI(setDirectories)(JNIEnv* env, jclass, jstring system_dir, jstring save_dir)
{
  std::lock_guard<std::mutex> lk(g_mutex);
  g_system_dir = JStr(env, system_dir);
  g_save_dir = JStr(env, save_dir);
}

JNIEXPORT void JNICALL JNI(setOption)(JNIEnv* env, jclass, jstring key, jstring value)
{
  std::lock_guard<std::mutex> lk(g_mutex);
  g_option_overrides[JStr(env, key)] = JStr(env, value);
  g_options_dirty = true;
}

JNIEXPORT void JNICALL JNI(clearOptions)(JNIEnv*, jclass)
{
  std::lock_guard<std::mutex> lk(g_mutex);
  g_option_overrides.clear();
  g_options_dirty = true;
}

JNIEXPORT jboolean JNICALL JNI(startGame)(JNIEnv* env, jclass, jstring path)
{
  if (g_running.load())
    return JNI_FALSE;
  {
    std::lock_guard<std::mutex> lk(g_mutex);
    g_game_path = JStr(env, path);
    g_load_done = false;
  }
  g_running = true;
  g_paused = false;
  g_thread = std::thread(EmuThread);
  std::unique_lock<std::mutex> lk(g_mutex);
  g_cv.wait(lk, [] { return g_load_done; });
  if (!g_load_result)
  {
    lk.unlock();
    g_running = false;
    g_thread.join();
    return JNI_FALSE;
  }
  g_game_loaded = true;
  return JNI_TRUE;
}

JNIEXPORT void JNICALL JNI(stopGame)(JNIEnv*, jclass)
{
  if (!g_running.load())
    return;
  g_running = false;
  if (g_thread.joinable())
    g_thread.join();
}

JNIEXPORT void JNICALL JNI(setSurface)(JNIEnv* env, jclass, jobject surface)
{
  ANativeWindow* win = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
  std::unique_lock<std::mutex> lk(g_mutex);
  if (g_pending_window)
    ANativeWindow_release(g_pending_window);
  g_pending_window = win;
  g_window_changed = true;
  if (!win && g_running.load())
  {
    // Must not return while the old window may still be in use: wait until the thread detaches it.
    lk.unlock();
    for (int i = 0; i < 200; i++)
    {
      {
        std::lock_guard<std::mutex> lk2(g_mutex);
        if (!g_window_changed)
          break;
      }
      std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
  }
}

JNIEXPORT void JNICALL JNI(setPaused)(JNIEnv*, jclass, jboolean paused) { g_paused = paused; }

JNIEXPORT void JNICALL JNI(setInput)(JNIEnv*, jclass, jint port, jint buttons, jint lx, jint ly, jint rx, jint ry)
{
  if (port < 0 || port > 1)
    return;
  g_buttons[port] = static_cast<uint32_t>(buttons);
  g_axes[port][0] = static_cast<int16_t>(lx);
  g_axes[port][1] = static_cast<int16_t>(ly);
  g_axes[port][2] = static_cast<int16_t>(rx);
  g_axes[port][3] = static_cast<int16_t>(ry);
}

JNIEXPORT void JNICALL JNI(setStereo)(JNIEnv*, jclass, jboolean enabled, jboolean swap, jfloat sep, jfloat k,
                                      jfloat conv, jboolean sprite_depth)
{
  std::lock_guard<std::mutex> lk(g_mutex);
  g_stereo_cfg.sprite_depth = sprite_depth;
  g_stereo_cfg.enabled = enabled;
  g_stereo_cfg.swap = swap;
  g_stereo_cfg.sep = sep;
  g_stereo_cfg.k = k;
  g_stereo_cfg.conv = conv;
}

JNIEXPORT void JNICALL JNI(setOutput)(JNIEnv*, jclass, jint mode, jboolean widescreen)
{
  g_output_mode = mode;
  g_widescreen = widescreen;
}

JNIEXPORT void JNICALL JNI(saveState)(JNIEnv* env, jclass, jstring path)
{
  std::lock_guard<std::mutex> lk(g_mutex);
  g_cmd = Cmd::SaveState;
  g_cmd_path = JStr(env, path);
}

JNIEXPORT void JNICALL JNI(loadState)(JNIEnv* env, jclass, jstring path)
{
  std::lock_guard<std::mutex> lk(g_mutex);
  g_cmd = Cmd::LoadState;
  g_cmd_path = JStr(env, path);
}

JNIEXPORT void JNICALL JNI(reset)(JNIEnv*, jclass)
{
  std::lock_guard<std::mutex> lk(g_mutex);
  g_cmd = Cmd::Reset;
}

JNIEXPORT jfloat JNICALL JNI(getFps)(JNIEnv*, jclass) { return g_fps.load(); }

JNIEXPORT jdouble JNICALL JNI(getCoreFps)(JNIEnv*, jclass) { return g_av.timing.fps; }

} // extern "C"
