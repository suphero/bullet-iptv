#!/usr/bin/env python3
"""Draws ZIPTV's icons for the iPhone, the Mac, the Android apps and the TV's banner. Needs Chrome and ffmpeg. Run from the repo's root."""
import base64, json, pathlib, subprocess, tempfile

GROUND, AMBER, INK = '#0F1E27', '#FFB547', '#F3F6F4'
# A play sign cut into three rows of a list; the white one is the chosen channel. Drawn in a square of 1024.
ROWS = (('M246 386V252A64 64 0 0 1 342 196.6L675.6 386Z', AMBER),
        ('M246 430H753.1L800 456.6A64 64 0 0 1 800 567.4L753.1 594H246Z', INK),
        ('M246 638H675.6L342 827.4A64 64 0 0 1 246 772Z', AMBER))
CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'


def png(html, w, h, out):
    out = pathlib.Path(out); out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as d:
        page = pathlib.Path(d, 'p.html'); page.write_text('<!DOCTYPE html><meta charset="utf-8"><style>body{margin:0;background:%s}</style>%s' % (GROUND, html), encoding='utf8')
        subprocess.run([CHROME, '--headless=new', '--disable-gpu', f'--user-data-dir={d}/c', f'--window-size={w},{h}', '--hide-scrollbars', f'--screenshot={d}/s.png', page.as_uri()], check=True, capture_output=True, timeout=60)
        subprocess.run(['ffmpeg', '-loglevel', 'error', '-y', '-i', f'{d}/s.png', '-pix_fmt', 'rgb24', str(out)], check=True)  # Apple refuses an icon with see-through parts


def svg(px): return f'<svg width="{px}" height="{px}" viewBox="0 0 1024 1024" style="display:block">' + ''.join(f'<path d="{d}" fill="{c}"/>' for d, c in ROWS) + '</svg>'


def vector(size, scale, shift, white=False):
    rows = ''.join(f'        <path android:fillColor="{"#FFFFFF" if white else c}" android:pathData="{d}" />\n' for d, c in ROWS)
    return (f'<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{size}dp" android:height="{size}dp" android:viewportWidth="{size}" android:viewportHeight="{size}">\n'
            f'    <group android:scaleX="{scale}" android:scaleY="{scale}" android:translateX="{shift}" android:translateY="{shift}">\n{rows}    </group>\n</vector>\n')


def write(path, text): path = pathlib.Path(path); path.parent.mkdir(parents=True, exist_ok=True); path.write_text(text, encoding='utf8')


ios = 'phone/ios/Assets.xcassets'
png(svg(1024), 1024, 1024, f'{ios}/AppIcon.appiconset/icon.png')
info = {'info': {'author': 'xcode', 'version': 1}}
write(f'{ios}/Contents.json', json.dumps(info, indent=2) + '\n')
write(f'{ios}/AppIcon.appiconset/Contents.json', json.dumps({'images': [{'filename': 'icon.png', 'idiom': 'universal', 'platform': 'ios', 'size': '1024x1024'}], **info}, indent=2) + '\n')

def mac_png(px, out):
    """The Mac does not cut the corners itself: the tile is 824 of 1024 with round corners, and nothing around it."""
    rows = ''.join(f'<path d="{d}" fill="{c}"/>' for d, c in ROWS)
    page_html = (f'<!DOCTYPE html><meta charset="utf-8"><style>body{{margin:0;background:transparent}}</style><svg width="{px}" height="{px}" viewBox="0 0 1024 1024" style="display:block">'
                 f'<rect x="100" y="100" width="824" height="824" rx="185" fill="{GROUND}"/><g transform="translate(100 100) scale({824 / 1024})">{rows}</g></svg>')
    with tempfile.TemporaryDirectory() as d:
        page = pathlib.Path(d, 'p.html'); page.write_text(page_html)
        subprocess.run([CHROME, '--headless=new', '--disable-gpu', f'--user-data-dir={d}/c', f'--window-size={px},{px}', '--hide-scrollbars', '--default-background-color=00000000',
                        f'--screenshot={out}', f'file://{page}'], check=True, capture_output=True)


mac = pathlib.Path('phone/macos/Assets.xcassets'); tile = mac / 'AppIcon.appiconset'; tile.mkdir(parents=True, exist_ok=True)
mac_png(1024, tile / '1024.png')
for px in (16, 32, 64, 128, 256, 512):
    subprocess.run(['sips', '-z', str(px), str(px), str(tile / '1024.png'), '--out', str(tile / f'{px}.png')], check=True, capture_output=True)
write(mac / 'Contents.json', json.dumps(info, indent=2) + '\n')
write(tile / 'Contents.json', json.dumps({'images': [{'filename': f'{n * k}.png', 'idiom': 'mac', 'scale': f'{k}x', 'size': f'{n}x{n}'} for n in (16, 32, 128, 256, 512) for k in (1, 2)], **info}, indent=2) + '\n')

for res in ('phone/android/app/src/main/res', 'box/app/src/main/res'):
    write(f'{res}/drawable/icon_front.xml', vector(108, 0.0703125, 18))  # 1024 on the 72 dp that a launcher shows of 108
    write(f'{res}/drawable/mark.xml', vector(24, 0.03, -3.4, white=True))  # notifications want one colour
    write(f'{res}/values/icon.xml', f'<?xml version="1.0" encoding="utf-8"?>\n<resources><color name="icon_ground">{GROUND}</color></resources>\n')
    write(f'{res}/mipmap-anydpi/icon.xml', '<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n    <background android:drawable="@color/icon_ground" />\n    <foreground android:drawable="@drawable/icon_front" />\n    <monochrome android:drawable="@drawable/icon_front" />\n</adaptive-icon>\n')

font = base64.b64encode(pathlib.Path('phone/assets/fonts/BricolageGrotesque-Bold.ttf').read_bytes()).decode()
png(f'<style>@font-face{{font-family:B;src:url(data:font/ttf;base64,{font})}}div{{display:flex;align-items:center;justify-content:center;gap:14px;height:360px;color:{INK};font:700 118px B}}</style><div>{svg(190)}<span>ZIPTV</span></div>', 640, 360, 'box/app/src/main/res/drawable-xxxhdpi/banner.png')
