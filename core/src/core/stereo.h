// Dual-Station: stereoscopic (half side-by-side) rendering settings.
// SPDX-License-Identifier: GPL-3.0-or-later
//
// Design (see docs/STEREO.md):
//  * PGXP keeps the precise W (= GTE SZ / 32768) of every projected vertex.
//    GPU_HW stores it per vertex in BatchVertex::sd (0 = depth unknown).
//  * The OpenGL backend keeps one VRAM (colour + depth + read copy) per eye
//    and replays every VRAM operation on both. Batch draws shift each vertex
//    horizontally in the vertex shader:
//        x_eye = x + eye * sep * k * (1 - conv / w)      eye = -1 left, +1 right
//    Vertices without depth (sprites, rects, lines, 2D polys, FMV uploads)
//    get disparity 0, i.e. they stay on the screen plane, identical in both.
//  * While no depth vertex has been seen, the right eye is "stale": only the
//    left VRAM is rendered and shown to both eyes. On the first depth vertex
//    the left VRAM is copied to the right one (they're identical up to that
//    point because all prior work had disparity 0) and dual rendering resumes.
#pragma once
#include <cstdint>

struct StereoSettings
{
  bool enabled = false;
  bool swap_eyes = false;
  // Max per-eye shift in native PSX pixels for a vertex at infinity.
  float separation = 3.0f;
  // Intensity multiplier ("k"); 1.0 = 100%. Hot-adjustable from the pad.
  float intensity = 1.0f;
  // Depth (in GTE SZ units, 0..65535) that lands on the screen plane.
  float convergence = 1000.0f;
};

extern StereoSettings g_stereo;

// Clamp for (1 - conv / w) so vertices very close to the camera don't explode.
// -0.5 as in the 3DS reference: pop-out is capped at half the maximum depth shift (comfort).
static constexpr float STEREO_MIN_FACTOR = -0.5f;
static constexpr float STEREO_MAX_FACTOR = 1.0f;
// Drawing areas smaller than this are treated as off-screen passes (no disparity); same bounds as the 3DS port.
static constexpr uint32_t STEREO_MIN_AREA_W = 255;
static constexpr uint32_t STEREO_MIN_AREA_H = 199;
