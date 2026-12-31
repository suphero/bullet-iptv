#!/usr/bin/env python3
"""Puts the UI toolkit's own host files where the builds look for them.

Only what Bullet IPTV changed in them is in the repository. The rest comes, byte for byte, from the packages that
package.lock names by hash: Blood keeps them in its cache and fetches them when they are not there.

    tools/host.py           copies what is missing or different
    tools/host.py --check   only says so, and ends with 1 when something is
"""
import filecmp, os, re, shutil, subprocess, sys

HOME = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
SHARED = ['ui_clips.h', 'ui_host_abi.h', 'ui_host_abi_gen.h', 'ui_icons.h', 'mac/ui_types.h']
APPLE = SHARED + ['ui_host_table.h', 'ui_ime.h', 'ui_inbox.h', 'ui_shell_core.h', 'mac/metal_mac.m', 'mac/shaders.metal.inc',
                  'mac/shaders.metallib', 'mac/shaders_metallib.inc', 'mac/shaders_msl.h', 'mac/ui_abi.h', 'mac/ui_types.metal.inc']
ANDROID = ['AndroidApp.h'] + ['host/' + f for f in (
    'a11y_announce.h', 'android_renderer.h', 'bootstrap_android.c', 'font_assets.h', 'native_activity.c', 'shaders/card.frag', 'shaders/card.vert',
    'shaders/text.frag', 'shaders/text.vert', 'shaders_card_spv.h', 'shaders_text_spv.h', 'text_android.c', 'text_android.h',
    'text_atlas_android.c', 'text_atlas_android.h', 'view_jni.inc', 'vulkan_android.h', 'vulkan_text_android.c', 'vulkan_text_android.h')]
JAVA = ['java/org/bloodlang/ui/BloodEditor.java']
# package, its files, where they go
SETS = [('ui', APPLE, 'phone/ios/host'), ('ui', SHARED + ['ui_ime.h'], 'phone/droid'), ('ui.android', ANDROID, 'phone/droid/android'),
        ('ui.android', JAVA, 'phone/android/app/src/main')]


def cached(package):
    """The folder of the package in Blood's cache."""
    for again in (False, True):
        if again: subprocess.run(['blood', 'pkg', 'fetch'], cwd=HOME, check=True, stdout=sys.stderr)
        out = subprocess.run(['blood', 'pkg', 'info', package], cwd=HOME, capture_output=True, text=True).stdout
        at = re.search(r'^\s*cached: (.+)$', out, re.M)
        if at and os.path.isdir(at[1].strip()): return at[1].strip()
    sys.exit(f'host.py: Blood has no copy of the package {package}')


def main():
    check = sys.argv[1:] == ['--check']
    if sys.argv[1:] and not check: sys.exit(__doc__)
    home = {p: cached(p) for p in {s[0] for s in SETS}}
    stale = []
    for package, files, to in SETS:
        for f in files:
            a, b = os.path.join(home[package], f), os.path.join(HOME, to, f)
            if os.path.exists(b) and filecmp.cmp(a, b, shallow=False): continue
            stale.append(os.path.join(to, f))
            if check: continue
            os.makedirs(os.path.dirname(b), exist_ok=True)
            shutil.copyfile(a, b)  # not its mode: the cache is read-only
    if check and stale: sys.exit('not as in the toolkit:\n' + '\n'.join(stale))


if __name__ == '__main__': main()
