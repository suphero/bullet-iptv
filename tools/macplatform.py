#!/usr/bin/env python3
"""Turns a static library Blood built for Mac Catalyst into one for a plain macOS app.

Blood's own macos target brings its whole window shell along; the Catalyst one leaves the shell to us. The code is
the same machine code for the same system libraries, only the label in each object differs.

usage: macplatform.py IN.a OUT.a
"""
import os, struct, subprocess, sys, tempfile

CATALYST, MACOS, BUILD_VERSION, OLDEST = 6, 1, 0x32, 15 << 16


def relabel(b: bytearray) -> int:
    magic, _, _, _, count = struct.unpack_from('<5I', b)
    if magic != 0xFEEDFACF:
        raise ValueError('not a 64-bit object')
    at, done = 32, 0
    for _ in range(count):
        cmd, size = struct.unpack_from('<2I', b, at)
        if cmd == BUILD_VERSION:
            if struct.unpack_from('<I', b, at + 8)[0] != CATALYST:
                raise ValueError('not built for Catalyst')
            struct.pack_into('<2I', b, at + 8, MACOS, OLDEST)
            done += 1
        at += size
    return done


def main(src: str, out: str) -> None:
    src, out = os.path.abspath(src), os.path.abspath(out)
    with tempfile.TemporaryDirectory() as d:
        subprocess.run(['ar', '-x', src], cwd=d, check=True)
        names = sorted(n for n in os.listdir(d) if n.endswith('.o'))
        for n in names:
            p = os.path.join(d, n)
            b = bytearray(open(p, 'rb').read())
            if relabel(b) != 1:
                raise ValueError(f'{n}: no label')
            os.chmod(p, 0o600)  # Blood packs them read-only
            open(p, 'wb').write(b)
        subprocess.run(['libtool', '-static', '-o', out, *names], cwd=d, check=True)


if __name__ == '__main__':
    main(*sys.argv[1:3])
