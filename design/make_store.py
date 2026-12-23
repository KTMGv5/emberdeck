#!/usr/bin/env python3
"""Makes the Google Play pictures: make_store.py <folder with raw screenshots> <output folder>. Needs Chrome."""
import base64, pathlib, subprocess, sys, tempfile
from PIL import Image

raw, out = map(pathlib.Path, sys.argv[1:]); out.mkdir(parents=True, exist_ok=True)
icon = (pathlib.Path(__file__).parent / 'icon.svg').read_text()
uri = lambda f: 'data:image/png;base64,' + base64.b64encode((raw / f'raw-{f}.png').read_bytes()).decode()
CITY = 'Game shown: µCity by AntonioND, CC BY-SA 4.0'
SHOTS = [
    ('1-play', 'ucity', 'Your classic games,<br>in your pocket', CITY),
    ('2-library', 'library', 'Your whole collection<br>in one place', 'Games shown: µCity (CC BY-SA 4.0), Tobu Tobu Girl (CC BY 4.0), Libbet, Thwaite'),
    ('3-buttons', 'tobu', 'Roll your thumb<br>to change direction', 'Game shown: Tobu Tobu Girl by Tangram Games, CC BY 4.0'),
    ('4-filters', 'thwaite', 'The look of<br>an old TV', 'Game shown: Thwaite by Damian Yerrick, GPL v3'),
    ('5-save', 'menu2', 'Save anywhere,<br>carry on later', CITY),
    ('6-folder', 'folder', 'Pick a folder,<br>add your own games', ''),
    ('7-sideways', 'ucity-wide', 'Turn your phone<br>for a bigger picture', CITY),
]
BASE = '''<meta charset="utf-8"><style>*{margin:0;box-sizing:border-box}body{overflow:hidden;background:#150C15;color:#FFF6EF;font-family:"Noto Sans",sans-serif}
.glow{position:absolute;border-radius:50%%;filter:blur(120px);opacity:.38}%s</style>'''

def render(name, html, w, h):
    with tempfile.TemporaryDirectory() as d:
        page = pathlib.Path(d) / 'p.html'; page.write_text(html)
        subprocess.run(['google-chrome', '--headless=new', '--hide-scrollbars', '--disable-gpu', f'--user-data-dir={d}/c', f'--window-size={w},{h}',
                        '--force-device-scale-factor=1', f'--screenshot={d}/o.png', page.as_uri()], check=True, capture_output=True)
        image = Image.open(f'{d}/o.png').crop((0, 0, w, h))
        image.convert('RGBA' if name == 'icon' else 'RGB').save(out / f'{name}.png', optimize=True)

for name, shot, title, credit in SHOTS:
    wide = shot.endswith('wide')
    pictures = [(shot, 'width:1010px;top:500px;border-radius:36px'), ('menu-wide', 'width:1010px;top:1060px;border-radius:36px')] if wide else [(shot, 'width:684px;top:344px;border-radius:44px')]
    render(name, BASE % ('h1{position:absolute;top:92px;width:100%;text-align:center;font-size:72px;line-height:1.2;font-weight:700}'
        'img{position:absolute;left:50%;transform:translateX(-50%);border:5px solid #5E4058;box-shadow:0 30px 90px #000a}'
        'p{position:absolute;bottom:24px;width:100%;text-align:center;font-size:22px;color:#C2ABB9}')
        + f'<div class="glow" style="width:800px;height:800px;left:-250px;top:-250px;background:#FF8A2B"></div><div class="glow" style="width:800px;height:800px;right:-300px;bottom:-200px;background:#C2264B"></div>'
        + f'<h1>{title}</h1>' + ''.join(f'<img src="{uri(f)}" style="{style}">' for f, style in pictures) + f'<p>{credit}</p>', 1080, 1920)
render('feature', BASE % ('svg{position:absolute;left:70px;top:130px;width:120px;height:120px;border-radius:28px}h1{position:absolute;left:70px;top:268px;font-size:68px}'
    'h2{position:absolute;left:72px;top:362px;font-size:27px;font-weight:400;color:#E8D5DF}img{position:absolute;right:60px;top:52px;width:270px;border-radius:26px;border:4px solid #5E4058;transform:rotate(5deg);box-shadow:0 20px 60px #000c}')
    + '<div class="glow" style="width:520px;height:520px;left:-120px;top:-120px;background:#FF8A2B"></div><div class="glow" style="width:520px;height:520px;right:-60px;bottom:-200px;background:#C2264B"></div>'
    + icon[icon.index('<svg'):] + f'<h1>Emberdeck</h1><h2>Your games, one place</h2><img src="{uri("ucity")}"><h2 style="top:462px;font-size:14px;color:#C2ABB9">{CITY}</h2>', 1024, 500)
render('icon', '<style>*{margin:0}svg{display:block;width:512px;height:512px}</style>' + icon[icon.index('<svg'):], 512, 512)
