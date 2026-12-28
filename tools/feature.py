"""The wide picture at the top of the Google Play page, 1024 by 500. usage: feature.py OUT.png     Needs Chrome, like icons.py."""
import base64, pathlib, sys
sys.path.insert(0, str(pathlib.Path(__file__).parent)); from icons import png, svg

ROOT = pathlib.Path(__file__).parent.parent
def data(p, kind): return f'data:{kind};base64,' + base64.b64encode(p.read_bytes()).decode()
def poster(k, x, y, w, turn): return f'<img src="{data(ROOT / "demo/posters" / f"{k}.jpg", "image/jpeg")}" style="position:absolute;left:{x}px;top:{y}px;width:{w}px;border-radius:12px;transform:rotate({turn}deg);box-shadow:0 14px 40px #000a">'

html = f'''<style>@font-face{{font-family:B;src:url({data(ROOT / "phone/assets/fonts/BricolageGrotesque-Bold.ttf", "font/ttf")})}}@font-face{{font-family:H;src:url({data(ROOT / "phone/assets/fonts/HankenGrotesk-Regular.ttf", "font/ttf")})}}
body{{margin:0;width:1024px;height:500px;overflow:hidden;position:relative;background:radial-gradient(900px 700px at 100% 30%,#2b4a58,#0f1e27 70%)}}</style>
{poster("spring", 560, -60, 200, 8)}{poster("sintel", 772, 20, 210, 8)}{poster("wingit", 532, 256, 200, 8)}{poster("bbb", 744, 348, 210, 8)}{poster("sprite", 996, 60, 200, 8)}
<div style="position:absolute;inset:0;background:linear-gradient(90deg,#0f1e27 44%,#0f1e2700 74%)"></div>
<div style="position:absolute;left:56px;top:112px">{svg(116)}</div>
<div style="position:absolute;left:64px;top:240px;color:#fff;font:74px/1 B;letter-spacing:-2px">Bullet IPTV</div>
<div style="position:absolute;left:66px;top:330px;color:#fffc;font:27px/1.3 H">A fast player for your own lists</div>'''
png(html, 1024, 500, pathlib.Path(sys.argv[1]))
