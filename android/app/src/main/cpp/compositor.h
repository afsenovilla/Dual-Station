// Dual-Station - final frame composition (mono / half side-by-side).
// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <GLES3/gl3.h>
#include <cstdint>

#include "layout.h"

class Compositor
{
public:
  bool Init();
  void Shutdown();

  // src_tex holds the core frame at [0,frame_w) x [0,frame_h), GL bottom-left origin.
  // If stereo_frame, the frame is [left eye | right eye], each frame_w / 2 wide.
  void Draw(GLuint src_tex, int tex_w, int tex_h, int frame_w, int frame_h, bool stereo_frame, OutputMode mode,
            float aspect, int out_w, int out_h);

private:
  void Blit(GLuint tex, float u0, float v0, float u1, float v1, const Rect& dst, int out_h);

  GLuint m_prog = 0;
  GLuint m_vao = 0;
  GLint m_loc_uv = -1;
  GLuint m_sampler = 0;
};
