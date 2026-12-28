#!/usr/bin/env python3
"""Compiles Blood's quad shaders for Android and packs them into shaders_spv.h. Usage: shade.py"""
import hashlib, os, re, struct, subprocess, tempfile
D = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../phone/droid/android/host/')
G = os.path.expanduser('~/Library/Android/sdk/ndk/28.2.13676358/shader-tools/darwin-x86_64/')
h = open(D + 'shaders_spv.h').read()
for kind in ('vert', 'frag'):
    src = D + 'shaders/quad.' + kind
    with tempfile.TemporaryDirectory() as t:
        o = t + '/o.spv'
        subprocess.run([G + 'glslc', '--target-env=vulkan1.1', '-O', src, '-o', o], check=True)
        subprocess.run([G + 'spirv-val', '--target-env', 'vulkan1.1', o], check=True)
        b = open(o, 'rb').read()
    w = ['0x%08xu' % x for x in struct.unpack('<%dI' % (len(b) // 4), b)]
    body = ''.join('    ' + ', '.join(w[i:i + 8]) + ',\n' for i in range(0, len(w), 8))
    h, n = re.subn(r'(k_blood_android_quad_%s_spv\[\] = \{\n).*?(\};)' % kind, lambda m: m[1] + body + m[2], h, count=1, flags=re.S); assert n == 1
    h, n = re.subn(r'(//   shaders/quad\.%s\s+)[0-9a-f]{64}' % kind, lambda m: m[1] + hashlib.sha256(open(src, 'rb').read()).hexdigest(), h); assert n == 1
open(D + 'shaders_spv.h', 'w').write(h)
