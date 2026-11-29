// Dual-Station - native crash recorder (SIGSEGV & co. in the core or the frontend).
// SPDX-License-Identifier: GPL-3.0-or-later
//
// Writes signal, fault address, thread and a backtrace as "lib.so+0xOFFSET (symbol)" to a file, then hands
// the signal back to the previous handler (Android's debuggerd), so the system tombstone is still produced.
// Offsets are relative to each library's load base: they can be symbolized later against the unstripped
// libraries that CI keeps as an artifact (llvm-addr2line -fipe lib.so 0xOFFSET).
#include <dlfcn.h>
#include <fcntl.h>
#include <signal.h>
#include <string.h>
#include <sys/prctl.h>
#include <unistd.h>
#include <unwind.h>
#include <cstdint>
#include <cstdio>

namespace {

char g_path[512];
struct sigaction g_old[32];
volatile sig_atomic_t g_in_handler = 0;
const int kSignals[] = {SIGSEGV, SIGBUS, SIGILL, SIGFPE, SIGABRT, SIGTRAP};

struct BtState
{
  uintptr_t* pcs;
  int n, max;
};

_Unwind_Reason_Code Unwind(struct _Unwind_Context* ctx, void* arg)
{
  BtState* s = static_cast<BtState*>(arg);
  uintptr_t pc = _Unwind_GetIP(ctx);
  if (pc && s->n < s->max)
    s->pcs[s->n++] = pc;
  return s->n < s->max ? _URC_NO_REASON : _URC_END_OF_STACK;
}

void Put(int fd, const char* s) { (void)!write(fd, s, strlen(s)); }

void PutHex(int fd, uintptr_t v)
{
  char b[2 + 16 + 1];
  int i = 18;
  b[i] = 0;
  do
  {
    b[--i] = "0123456789abcdef"[v & 15];
    v >>= 4;
  } while (v && i > 2);
  b[--i] = 'x';
  b[--i] = '0';
  Put(fd, b + i);
}

const char* Base(const char* p)
{
  const char* s = strrchr(p, '/');
  return s ? s + 1 : p;
}

void Handler(int sig, siginfo_t* info, void* uctx)
{
  if (!g_in_handler)
  {
    g_in_handler = 1;
    int fd = open(g_path, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0)
    {
      char tname[32] = {0};
      prctl(PR_GET_NAME, tname, 0, 0, 0);
      Put(fd, "Native crash: signal ");
      char num[8];
      snprintf(num, sizeof(num), "%d", sig);
      Put(fd, num);
      Put(fd, " (");
      Put(fd, strsignal(sig));
      Put(fd, ") code ");
      snprintf(num, sizeof(num), "%d", info ? info->si_code : 0);
      Put(fd, num);
      Put(fd, " fault addr ");
      PutHex(fd, info ? reinterpret_cast<uintptr_t>(info->si_addr) : 0);
      Put(fd, "\nThread: ");
      Put(fd, tname);
      Put(fd, "\nBacktrace:\n");

      uintptr_t pcs[48];
      BtState st{pcs, 0, 48};
      _Unwind_Backtrace(Unwind, &st);
      for (int i = 0; i < st.n; i++)
      {
        Dl_info di{};
        Put(fd, "  #");
        snprintf(num, sizeof(num), "%02d ", i);
        Put(fd, num);
        if (dladdr(reinterpret_cast<void*>(pcs[i]), &di) && di.dli_fname)
        {
          Put(fd, Base(di.dli_fname));
          Put(fd, "+");
          PutHex(fd, pcs[i] - reinterpret_cast<uintptr_t>(di.dli_fbase));
          if (di.dli_sname)
          {
            Put(fd, " (");
            Put(fd, di.dli_sname);
            Put(fd, ")");
          }
        }
        else
        {
          PutHex(fd, pcs[i]);
        }
        Put(fd, "\n");
      }
      close(fd);
    }
  }
  // Chain to the previous handler (debuggerd) and let the process die as usual.
  struct sigaction* old = (sig > 0 && sig < 32) ? &g_old[sig] : nullptr;
  if (old && (old->sa_flags & SA_SIGINFO) && old->sa_sigaction)
    old->sa_sigaction(sig, info, uctx);
  else if (old && old->sa_handler != SIG_IGN && old->sa_handler != SIG_DFL && old->sa_handler)
    old->sa_handler(sig);
  else
  {
    signal(sig, SIG_DFL);
    raise(sig);
  }
}

} // namespace

void InstallNativeCrashHandler(const char* path)
{
  snprintf(g_path, sizeof(g_path), "%s", path);
  // Alternate stack so a stack overflow can still be reported.
  static char alt[64 * 1024];
  stack_t ss{};
  ss.ss_sp = alt;
  ss.ss_size = sizeof(alt);
  sigaltstack(&ss, nullptr);
  for (int s : kSignals)
  {
    struct sigaction sa{};
    sa.sa_sigaction = Handler;
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigemptyset(&sa.sa_mask);
    sigaction(s, &sa, &g_old[s]);
  }
}
