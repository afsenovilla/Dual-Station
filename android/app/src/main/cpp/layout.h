// Dual-Station - output layout maths (no GL dependency, unit-tested on the host).
// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <cmath>

enum class OutputMode : int
{
  Mono2D = 0,       // normal 2D, pillarboxed over the whole screen
  SBSSameFrame = 1, // HSBS with the same (mono) frame in both halves - format test
  SBSStereo = 2,    // HSBS with the core's left/right eye images
};

struct Rect
{
  int x, y, w, h;
};

// Pure layout maths (unit-tested on the host, see tests/layout_test.cpp).
// For HSBS the pillarbox is computed on the full output (e.g. 1920x1080), then
// each eye's rectangle is squeezed horizontally into its half, so that after
// the TV stretches each half back to full width the picture has the correct
// aspect ratio.
struct EyeLayout
{
  Rect left;  // left half (or the whole picture in mono)
  Rect right; // right half (unused in mono)
};

inline EyeLayout ComputeLayout(OutputMode mode, int out_w, int out_h, float aspect)
{
  // Picture rectangle on the *full* screen: full height, width from the aspect ratio.
  int pic_w = static_cast<int>(std::lround(out_h * aspect));
  int pic_h = out_h;
  if (pic_w > out_w)
  {
    pic_w = out_w;
    pic_h = static_cast<int>(std::lround(out_w / aspect));
  }
  const int pic_y = (out_h - pic_h) / 2;

  EyeLayout l{};
  if (mode == OutputMode::Mono2D)
  {
    l.left = {(out_w - pic_w) / 2, pic_y, pic_w, pic_h};
    l.right = l.left;
    return l;
  }

  // HSBS: each half is out_w/2 wide and gets stretched x2 by the TV.
  const int half_w = out_w / 2;
  const int eye_w = pic_w / 2;
  const int eye_x = (half_w - eye_w) / 2;
  l.left = {eye_x, pic_y, eye_w, pic_h};
  l.right = {half_w + eye_x, pic_y, eye_w, pic_h};
  return l;
}

