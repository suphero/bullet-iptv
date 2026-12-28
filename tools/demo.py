#!/usr/bin/env python3
"""Makes demo/: a list of freely licensed films for trying the app, with posters made from their stills.
usage: demo.py [STILLS_DIR]   (KEY.jpg for every film below; without it only the list is written). Needs Chrome and ffmpeg, like icons.py."""
import base64, pathlib, subprocess, sys, tempfile
import os; os.chdir(pathlib.Path(__file__).resolve().parent.parent)
CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
RAW = 'https://raw.githubusercontent.com/suphero/bullet-iptv/main/demo'
A = 'https://archive.org/download/'
# key, name, group, address, where the poster's middle lies in the still (0 to 1), size of the title
FILMS = (
    ('sintel', 'Sintel (2010)', 'Open films', A + 'Sintel/sintel-2048-stereo.mp4', .36, 124),
    ('spring', 'Spring (2019)', 'Open films', A + 'spring_blenderopenmovie/Spring%20-%20Blender%20Open%20Movie%20-%20YouTube.mkv', .58, 124),
    ('cosmos', 'Cosmos Laundromat (2015)', 'Open films', A + 'CosmosLaundromatFirstCycle/Cosmos%20Laundromat%20-%20First%20Cycle%20%281080p%29.mp4', .2, 92),
    ('bbb', 'Big Buck Bunny (2008)', 'Open films', A + 'BigBuckBunnyFULLHD60FPS/Big%20Buck%20Bunny%20-%20FULL%20HD%2060FPS.mp4', .44, 108),
    ('wingit', 'Wing It! (2023)', 'Open films', A + 'wing_it/wing_it.mp4', .47, 124),
    ('sprite', 'Sprite Fright (2021)', 'Open films', A + 'sprite-fright/Sprite%20Fright%20-%20Open%20Movie%20by%20Blender%20Studio-804p.mp4', .6, 112),
    ('hero', 'Hero (2018)', 'Open films', A + 'hero_20260106/hero.mp4', .5, 124),
    ('tears', 'Tears of Steel (2012)', 'Open films', A + 'tearsofsteelblendervfxopenmovie800p/Tears%20of%20Steel%20-%20Blender%20VFX%20Open%20Movie%20800p.mp4', .64, 108),
    ('charge', 'Charge (2022)', 'Open films', A + 'charge-blender-open-movie-1608p/Charge%20-%20Blender%20Open%20Movie%201608p.mp4', .55, 124),
    ('elephants', 'Elephants Dream (2006)', 'Open films', A + 'ElephantsDream_628/ElephantsDream_720p_DivXPlus.mkv', .65, 96),
    ('cam1', 'Caminandes S01 E01', 'Series', A + 'Caminandes1LlamaDrama/01_llama_drama_1080p.mp4', .45, 92),
    ('cam2', 'Caminandes S01 E02', 'Series', A + 'Caminandes2GranDillama/02_gran_dillama_1080p.mp4', .55, 92),
    ('cam3', 'Caminandes S01 E03', 'Series', A + 'CaminandesLlamigos/Caminandes_%20Llamigos-1080p.mp4', .4, 92),
)
CHANNELS = (('Live test stream', 'Channels', 'https://demo.unified-streaming.com/k8s/live/stable/live.isml/.m3u8'),
            ('Big Buck Bunny (HLS)', 'Channels', 'https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8'))

font = base64.b64encode(pathlib.Path('phone/assets/fonts/BricolageGrotesque-Bold.ttf').read_bytes()).decode()
out = pathlib.Path('demo/posters'); out.mkdir(parents=True, exist_ok=True)
for key, name, _, _, at, size in FILMS if len(sys.argv) > 1 else ():
    still = base64.b64encode(pathlib.Path(sys.argv[1], key + '.jpg').read_bytes()).decode(); title = name.split(' (')[0].split(' S0')[0]
    page = f'''<!DOCTYPE html><meta charset="utf-8"><style>@font-face{{font-family:B;src:url(data:font/ttf;base64,{font})}}body{{margin:0;width:600px;height:900px;overflow:hidden;position:relative;background:#000}}
img{{position:absolute;height:900px;top:0;left:0}}p{{position:absolute;inset:auto 0 0 0;margin:0;padding:220px 36px 44px;background:linear-gradient(transparent,rgba(0,0,0,.72));color:#fff;font:700 {size}px/.92 B;letter-spacing:-.03em}}</style>
<img src="data:image/jpeg;base64,{still}">{'' if key.startswith('cam') else f'<p>{title}</p>'}<script>onload=()=>{{const i=document.images[0],w=i.width;i.style.left=-Math.min(Math.max(w*{at}-300,0),w-600)+'px'}}</script>'''
    with tempfile.TemporaryDirectory() as d:
        f = pathlib.Path(d, 'p.html'); f.write_text(page, encoding='utf8')
        subprocess.run([CHROME, '--headless=new', '--disable-gpu', f'--user-data-dir={d}/c', '--window-size=600,900', '--hide-scrollbars', f'--screenshot={d}/s.png', f.as_uri()], check=True, capture_output=True, timeout=60)
        subprocess.run(['ffmpeg', '-loglevel', 'error', '-y', '-i', f'{d}/s.png', '-q:v', '3', str(out / f'{key}.jpg')], check=True)

text = '#EXTM3U\n' + ''.join(f'#EXTINF:-1 group-title="{g}",{n}\n{u}\n' for n, g, u in CHANNELS)
text += ''.join(f'#EXTINF:-1 tvg-logo="{RAW}/posters/{k}.jpg" group-title="{g}",{n}\n{u}\n' for k, n, g, u, _, _ in FILMS)
pathlib.Path('demo/demo.m3u').write_text(text, encoding='utf8')
