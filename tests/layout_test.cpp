// Host unit test for the HSBS pillarbox maths: g++ -std=c++17 -I android/app/src/main/cpp tests/layout_test.cpp
#include "layout.h"
#include <cstdio>
#include <cstdlib>

static int fails = 0;
static void expect(const char* what, const Rect& r, int x, int y, int w, int h)
{
  if (r.x != x || r.y != y || r.w != w || r.h != h)
  {
    std::printf("FAIL %s: got {%d,%d,%d,%d} want {%d,%d,%d,%d}\n", what, r.x, r.y, r.w, r.h, x, y, w, h);
    fails++;
  }
  else
    std::printf("ok   %s {%d,%d,%d,%d}\n", what, r.x, r.y, r.w, r.h);
}

int main()
{
  // 4:3 on 1920x1080: full picture 1440x1080 at x=240. In HSBS each eye is 720x1080 centred in its 960 half.
  EyeLayout m = ComputeLayout(OutputMode::Mono2D, 1920, 1080, 4.0f / 3.0f);
  expect("mono 4:3", m.left, 240, 0, 1440, 1080);
  EyeLayout s = ComputeLayout(OutputMode::SBSStereo, 1920, 1080, 4.0f / 3.0f);
  expect("sbs 4:3 left", s.left, 120, 0, 720, 1080);
  expect("sbs 4:3 right", s.right, 1080, 0, 720, 1080);
  // After the TV stretches each half x2: left eye spans 240..1680 -> same as mono. That's the requirement.
  if (s.left.x * 2 != m.left.x || s.left.w * 2 != m.left.w) { std::printf("FAIL stretch check\n"); fails++; }
  // 16:9 fills each half completely.
  EyeLayout w = ComputeLayout(OutputMode::SBSSameFrame, 1920, 1080, 16.0f / 9.0f);
  expect("sbs 16:9 left", w.left, 0, 0, 960, 1080);
  expect("sbs 16:9 right", w.right, 960, 0, 960, 1080);
  // Wrong approach would be pillarboxing on 960x1080 (=> 960 wide eye, deformed). Make sure we don't.
  if (s.left.w == 960) { std::printf("FAIL pillarbox computed on the half\n"); fails++; }
  std::printf(fails ? "%d FAILED\n" : "all passed\n", fails);
  return fails ? EXIT_FAILURE : EXIT_SUCCESS;
}
