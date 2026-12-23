#!/usr/bin/env python3
"""Makes the Google Play pictures: make_store.py <folder with raw screenshots> <output folder>. Needs Chrome."""
import base64, pathlib, subprocess, sys, tempfile
from PIL import Image

raw, out = map(pathlib.Path, sys.argv[1:]); out.mkdir(parents=True, exist_ok=True)
icon = (pathlib.Path(__file__).parent / 'icon.svg').read_text()
uri = lambda f: 'data:image/png;base64,' + base64.b64encode((raw / f'raw-{f}.png').read_bytes()).decode()
CITY = 'Game shown: µCity by AntonioND, CC BY-SA 4.0'
FOUR = 'Games shown: µCity (CC BY-SA 4.0), Tobu Tobu Girl (CC BY 4.0), Libbet, Thwaite'
THEMES = ['ember', 'daylight', 'tide', 'arcade', 'black', 'pocket']

def phone(f, style): return f'<img src="{uri(f)}" style="{style}">'
def one(f): return phone(f, 'left:198px;width:684px;top:344px;border-radius:44px')
def grid(names): return ''.join(phone(f, f'left:{45 + n % 3 * 340}px;top:{330 + n // 3 * 760}px;width:310px;border-width:4px;border-radius:24px') for n, f in enumerate(names))
def stack(names): return ''.join(phone(f, f'left:60px;top:{346 + n * 484}px;width:960px;border-radius:34px') for n, f in enumerate(names))
SHOTS = [
    ('1-play', one('ucity-galaxy'), 'Your classic games,<br>in your pocket', CITY),
    ('2-skins', grid(['ucity-clear', 'tobu-walnut', 'thwaite-neon', 'ucity-gold', 'thwaite-carbon', 'ucity-galaxy']), 'Pick a skin<br>for your buttons', FOUR.replace(' Libbet,', '')),
    ('3-sideways', stack(['ucity-gold-wide', 'thwaite-neon-wide', 'ucity-galaxy-wide']), 'Turn your phone and<br>it fits like a handheld', 'Games shown: µCity by AntonioND, CC BY-SA 4.0, and Thwaite by Damian Yerrick, GPL v3'),
    ('4-library', one('library-ember'), 'Your whole collection<br>in one place', FOUR),
    ('5-themes', grid(['library-' + t for t in THEMES]), 'Six themes,<br>from dark to daylight', FOUR),
    ('6-buttons', one('tobu-walnut'), 'Roll your thumb<br>to change direction', 'Game shown: Tobu Tobu Girl by Tangram Games, CC BY 4.0'),
    ('7-filters', one('thwaite-carbon'), 'The look of<br>an old TV', 'Game shown: Thwaite by Damian Yerrick, GPL v3'),
    ('8-save', one('menu'), 'Save anywhere,<br>carry on later', CITY),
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

for name, pictures, title, credit in SHOTS:
    render(name, BASE % ('h1{position:absolute;top:92px;width:100%;text-align:center;font-size:72px;line-height:1.2;font-weight:700}'
        'img{position:absolute;border:5px solid #5E4058;box-shadow:0 30px 90px #000a}'
        'p{position:absolute;bottom:24px;width:100%;text-align:center;font-size:22px;color:#C2ABB9}')
        + f'<div class="glow" style="width:800px;height:800px;left:-250px;top:-250px;background:#FF8A2B"></div><div class="glow" style="width:800px;height:800px;right:-300px;bottom:-200px;background:#C2264B"></div>'
        + f'<h1>{title}</h1>{pictures}<p>{credit}</p>', 1080, 1920)
render('feature', BASE % ('svg{position:absolute;left:48px;top:130px;width:120px;height:120px;border-radius:28px}h1{position:absolute;left:48px;top:268px;font-size:64px}'
    'h2{position:absolute;left:50px;top:362px;font-size:27px;font-weight:400;color:#E8D5DF}img{position:absolute;width:212px;border-radius:22px;border:4px solid #5E4058;box-shadow:0 20px 60px #000c}')
    + '<div class="glow" style="width:520px;height:520px;left:-120px;top:-120px;background:#FF8A2B"></div><div class="glow" style="width:520px;height:520px;right:-60px;bottom:-200px;background:#C2264B"></div>'
    + icon[icon.index('<svg'):] + '<h1>Emberdeck</h1><h2>Your games, one place</h2>'
    + phone('thwaite-neon', 'left:462px;top:72px;transform:rotate(-8deg)') + phone('ucity-gold', 'left:798px;top:72px;transform:rotate(8deg)') + phone('ucity-galaxy', 'left:630px;top:28px')
    + '<h2 style="top:452px;font-size:14px;color:#C2ABB9">Games shown: µCity by AntonioND, CC BY-SA 4.0,<br>and Thwaite by Damian Yerrick, GPL v3</h2>', 1024, 500)
render('icon', '<style>*{margin:0}svg{display:block;width:512px;height:512px}</style>' + icon[icon.index('<svg'):], 512, 512)
