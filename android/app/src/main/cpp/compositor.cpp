// Dual-Station - final frame composition (mono / half side-by-side).
// SPDX-License-Identifier: GPL-3.0-or-later
#include "compositor.h"

static const char* VS = R"(#version 300 es
uniform vec4 u_uv; // u0 v0 u1 v1
out vec2 v_uv;
void main()
{
  vec2 p = vec2(float(gl_VertexID & 1), float((gl_VertexID >> 1) & 1));
  v_uv = mix(u_uv.xy, u_uv.zw, p);
  gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
)";

static const char* FS = R"(#version 300 es
precision mediump float;
uniform sampler2D samp0;
in vec2 v_uv;
out vec4 o_col;
void main() { o_col = vec4(texture(samp0, v_uv).rgb, 1.0); }
)";

static GLuint Compile(GLenum type, const char* src)
{
  GLuint s = glCreateShader(type);
  glShaderSource(s, 1, &src, nullptr);
  glCompileShader(s);
  GLint ok = 0;
  glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
  if (!ok)
  {
    glDeleteShader(s);
    return 0;
  }
  return s;
}

bool Compositor::Init()
{
  GLuint vs = Compile(GL_VERTEX_SHADER, VS);
  GLuint fs = Compile(GL_FRAGMENT_SHADER, FS);
  if (!vs || !fs)
    return false;
  m_prog = glCreateProgram();
  glAttachShader(m_prog, vs);
  glAttachShader(m_prog, fs);
  glLinkProgram(m_prog);
  glDeleteShader(vs);
  glDeleteShader(fs);
  GLint ok = 0;
  glGetProgramiv(m_prog, GL_LINK_STATUS, &ok);
  if (!ok)
    return false;
  m_loc_uv = glGetUniformLocation(m_prog, "u_uv");
  glUseProgram(m_prog);
  glUniform1i(glGetUniformLocation(m_prog, "samp0"), 0);
  glGenVertexArrays(1, &m_vao);
  glGenSamplers(1, &m_sampler);
  glSamplerParameteri(m_sampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
  glSamplerParameteri(m_sampler, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
  glSamplerParameteri(m_sampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
  glSamplerParameteri(m_sampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
  return true;
}

void Compositor::Shutdown()
{
  if (m_prog)
    glDeleteProgram(m_prog);
  if (m_vao)
    glDeleteVertexArrays(1, &m_vao);
  if (m_sampler)
    glDeleteSamplers(1, &m_sampler);
  m_prog = m_vao = m_sampler = 0;
}

void Compositor::Blit(GLuint tex, float u0, float v0, float u1, float v1, const Rect& dst, int out_h)
{
  (void)out_h;
  glViewport(dst.x, dst.y, dst.w, dst.h);
  glUniform4f(m_loc_uv, u0, v0, u1, v1);
  glBindTexture(GL_TEXTURE_2D, tex);
  glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

void Compositor::Draw(GLuint src_tex, int tex_w, int tex_h, int frame_w, int frame_h, bool stereo_frame,
                      OutputMode mode, float aspect, int out_w, int out_h)
{
  glBindFramebuffer(GL_FRAMEBUFFER, 0);
  glDisable(GL_SCISSOR_TEST);
  glDisable(GL_DEPTH_TEST);
  glDisable(GL_BLEND);
  glDisable(GL_CULL_FACE);
  glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
  glViewport(0, 0, out_w, out_h);
  glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
  glClear(GL_COLOR_BUFFER_BIT);
  if (!src_tex || frame_w <= 0 || frame_h <= 0)
    return;

  glUseProgram(m_prog);
  glBindVertexArray(m_vao);
  glActiveTexture(GL_TEXTURE0);
  glBindSampler(0, m_sampler);

  const EyeLayout l = ComputeLayout(mode, out_w, out_h, aspect);
  const float tw = static_cast<float>(tex_w), th = static_cast<float>(tex_h);
  const float v1 = frame_h / th;
  const int eye_w = stereo_frame ? frame_w / 2 : frame_w;

  // Left eye (or mono) image = [0, eye_w); right eye = [eye_w, 2*eye_w) if stereo_frame, else the same.
  Blit(src_tex, 0.0f, 0.0f, eye_w / tw, v1, l.left, out_h);
  if (mode != OutputMode::Mono2D)
  {
    const float r0 = stereo_frame ? eye_w / tw : 0.0f;
    const float r1 = stereo_frame ? (2 * eye_w) / tw : eye_w / tw;
    Blit(src_tex, r0, 0.0f, r1, v1, l.right, out_h);
  }
  glBindSampler(0, 0);
}
