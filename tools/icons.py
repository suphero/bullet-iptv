#!/usr/bin/env python3
"""Draws Bullet IPTV's icons for the iPhone, the Mac, the Android apps and the TV's banner. Needs Chrome and ffmpeg. Run from the repo's root."""
import base64, json, pathlib, subprocess, tempfile

GROUND, AMBER, INK = '#0F1E27', '#FFB547', '#F3F6F4'
# A play sign with a bullet leaving it. Drawn in a square of 1024.
ROWS = (('M196 241.8A62 62 0 0 1 289.2 188.2L694.7 424H528.8A32.8 32.8 0 0 0 496 456.8V567.2A32.8 32.8 0 0 0 528.8 600H694.7L289.2 835.8A62 62 0 0 1 196 782.2Z', AMBER),
        ('M540.5 448H643V576H540.5A20.5 20.5 0 0 1 520 555.5V468.5A20.5 20.5 0 0 1 540.5 448Z', INK),
        ('M660.3 448H681C746.5 448 792.8 480 815.5 503A12.4 12.4 0 0 1 815.5 521C792.8 544 746.5 576 681 576H660.3Z', INK))
CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'


def png(html, w, h, out, clear=False):
    out = pathlib.Path(out); out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as d:
        page = pathlib.Path(d, 'p.html'); page.write_text('<!DOCTYPE html><meta charset="utf-8"><style>body{margin:0;background:%s}</style>%s' % ('transparent' if clear else GROUND, html), encoding='utf8')
        subprocess.run([CHROME, '--headless=new', '--disable-gpu', f'--user-data-dir={d}/c', f'--window-size={w},{h}', '--hide-scrollbars', *(['--default-background-color=00000000'] if clear else []), f'--screenshot={d}/s.png', page.as_uri()], check=True, capture_output=True, timeout=60)
        subprocess.run(['ffmpeg', '-loglevel', 'error', '-y', '-i', f'{d}/s.png', '-pix_fmt', 'rgba' if clear else 'rgb24', str(out)], check=True)  # Apple refuses an icon with see-through parts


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
png(f'<style>@font-face{{font-family:B;src:url(data:font/ttf;base64,{font})}}div{{display:flex;align-items:center;justify-content:center;gap:10px;height:360px;color:{INK};font:700 84px B;white-space:nowrap}}</style><div>{svg(150)}<span>Bullet IPTV</span></div>', 640, 360, 'box/app/src/main/res/drawable-xxxhdpi/banner.png')

# What a Chromecast's pictures are signed with
png(f'<style>@font-face{{font-family:B;src:url(data:font/ttf;base64,{font})}}div{{display:flex;align-items:center;justify-content:flex-end;gap:0;height:72px;color:{INK};font:700 40px B;white-space:nowrap}}</style><div>{svg(104)}Bullet IPTV</div>', 360, 72, 'phone/assets/signature.png', clear=True)

# The Apple TV: an icon of two layers that move against each other, and the pictures above the row of apps.
tv = pathlib.Path('appletv/Assets.xcassets'); brand = tv / 'Brand.brandassets'


def mark(h, w=None):
    """The logo alone, h high, in the middle of a see-through picture."""
    return f'<div style="width:{w or h}px;height:{h}px;display:flex;align-items:center;justify-content:center">{svg(h)}</div>'


def contents(d, o): write(d / 'Contents.json', json.dumps({**o, **info}, indent=2) + '\n')


def stack(name, w, h, scales):
    d = brand / f'{name}.imagestack'
    contents(d, {'layers': [{'filename': 'Front.imagestacklayer'}, {'filename': 'Back.imagestacklayer'}]})
    for layer in ('Front', 'Back'):
        contents(d / f'{layer}.imagestacklayer', {}); c = d / f'{layer}.imagestacklayer/Content.imageset'
        contents(c, {'images': [{'filename': f'{s}.png', 'idiom': 'tv', 'scale': f'{s}x'} for s in scales]})
        for s in scales:
            if layer == 'Front': png(mark(h * s, w * s), w * s, h * s, c / f'{s}.png', True)
            else: png(f'<div style="width:{w * s}px;height:{h * s}px;background:linear-gradient(160deg,#1c3644,{GROUND} 70%)"></div>', w * s, h * s, c / f'{s}.png')


def shelf(name, w):
    d = brand / f'{name}.imageset'; contents(d, {'images': [{'filename': f'{s}.png', 'idiom': 'tv', 'scale': f'{s}x'} for s in (1, 2)]})
    for s in (1, 2):
        png(f'<style>@font-face{{font-family:B;src:url(data:font/ttf;base64,{font})}}div{{width:{w * s}px;height:{720 * s}px;display:flex;align-items:center;justify-content:center;background:linear-gradient(160deg,#1c3644,{GROUND} 70%);font:700 {120 * s}px B;color:#fff}}svg{{margin-right:{-20 * s}px}}</style><div>{svg(420 * s)}Bullet IPTV</div>', w * s, 720 * s, d / f'{s}.png')


stack('Icon', 400, 240, (1, 2)); stack('Store', 1280, 768, (1,)); shelf('Shelf', 1920); shelf('Wide', 2320)
contents(brand, {'assets': [{'filename': 'Store.imagestack', 'idiom': 'tv', 'role': 'primary-app-icon', 'size': '1280x768'}, {'filename': 'Icon.imagestack', 'idiom': 'tv', 'role': 'primary-app-icon', 'size': '400x240'},
                            {'filename': 'Wide.imageset', 'idiom': 'tv', 'role': 'top-shelf-image-wide', 'size': '2320x720'}, {'filename': 'Shelf.imageset', 'idiom': 'tv', 'role': 'top-shelf-image', 'size': '1920x720'}]})
png(mark(400), 400, 400, tv / 'Mark.imageset/mark.png', True); contents(tv / 'Mark.imageset', {'images': [{'filename': 'mark.png', 'idiom': 'tv', 'scale': '1x'}]}); contents(tv, {})
