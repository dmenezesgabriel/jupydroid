"""Name the syscall Android's seccomp filter traps while `ipython` starts.

Installs a `SA_SIGINFO` handler for SIGSYS through `sigaction(2)` and reads `si_syscall` out of the
128-byte `siginfo_t` the kernel fills: `si_signo/errno/code` at 0/4/8, the `_sifields` union at 16,
and `_sigsys.{_call_addr,_syscall,_arch}` at 16/24/28 (asm-generic's layout for every 64-bit ABI but
mips and powerpc). `si_code` 1 is `SYS_SECCOMP`.

The handler returns before the interpreter's startup needs the answer, so the run ends at
`os._exit` with the number rather than in a `Bad system call`. `import IPython` alone does not
trap; the interpreter's own startup does, so the probe runs what `ipython -c` runs.

    .venv/bin/python ipython-sigsys-probe.py
"""

import ctypes
import os
import signal
import struct
import sys

SA_SIGINFO = 0x4

libc = ctypes.CDLL(None, use_errno=True)


class Sigaction(ctypes.Structure):
    _fields_ = [
        ("sa_sigaction", ctypes.c_void_p),
        ("sa_mask", ctypes.c_ubyte * 128),
        ("sa_flags", ctypes.c_int),
        ("sa_restorer", ctypes.c_void_p),
    ]


HANDLER = ctypes.CFUNCTYPE(None, ctypes.c_int, ctypes.c_void_p, ctypes.c_void_p)
libc.sigaction.argtypes = [ctypes.c_int, ctypes.POINTER(Sigaction), ctypes.c_void_p]
libc.sigaction.restype = ctypes.c_int


def on_sigsys(signo: int, info: int, context: int) -> None:
    raw = ctypes.string_at(info, 128)
    _, errno_, code = struct.unpack_from("iii", raw, 0)
    call_addr, syscall_number, arch = struct.unpack_from("Qii", raw, 16)
    os.write(
        2,
        (
            f"HANDLER signo={signo} errno={errno_} code={code} "
            f"call=0x{call_addr:x} syscall={syscall_number} arch={arch}\n"
        ).encode(),
    )
    os._exit(0)


def main() -> int:
    handler = HANDLER(on_sigsys)
    action = Sigaction()
    action.sa_sigaction = ctypes.cast(handler, ctypes.c_void_p).value
    action.sa_flags = SA_SIGINFO
    if libc.sigaction(signal.SIGSYS, ctypes.byref(action), None) != 0:
        print(f"sigaction failed: {ctypes.get_errno()}")
        return 1
    os.write(2, f"interpreter: {sys.executable}\n".encode())
    # The import alone does not trap; the interpreter's own startup does, so run the same thing
    # `ipython -c` runs and let the handler name the syscall that stops it.
    import IPython

    IPython.start_ipython(argv=["-c", "print(6*7)"])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
