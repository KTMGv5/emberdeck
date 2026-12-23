#!/usr/bin/env python3
"""Writes the launcher icon (adaptive, themed and round) and design/icon.svg from one set of shapes."""
from pathlib import Path
ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / 'app/src/main/res'

FLAME = ('M57,19 C59.5,32 80,42 80,62.5 C80,77.5 68.5,88 54,88 C39.5,88 28,77.5 28,62.5 '
         'C28,51.5 34.5,45.5 37.5,36.5 C41,40 43.2,43.8 44,48.5 C51.5,41.5 57,31.5 57,19 Z')
def pad(cx, cy, reach, half, r):  # a D-pad with rounded ends
    a, b, t = cx - reach, cx + reach, reach - r
    return (f'M{cx-half},{cy-t} a{r},{r} 0 0 1 {r},-{r} h{2*(half-r)} a{r},{r} 0 0 1 {r},{r} V{cy-half} H{cx+t} '
            f'a{r},{r} 0 0 1 {r},{r} v{2*(half-r)} a{r},{r} 0 0 1 -{r},{r} H{cx+half} V{cy+t} '
            f'a{r},{r} 0 0 1 -{r},{r} h-{2*(half-r)} a{r},{r} 0 0 1 -{r},-{r} V{cy+half} H{cx-t} '
            f'a{r},{r} 0 0 1 -{r},-{r} v-{2*(half-r)} a{r},{r} 0 0 1 {r},-{r} H{cx-half} Z')
def arrows(cx, cy, tip, size):  # drawn inside the cut-out, so they come out in the flame's colour
    out = ''
    for dx, dy in ((0, -1), (1, 0), (0, 1), (-1, 0)):
        bx, by = cx + dx * (tip - size), cy + dy * (tip - size)
        out += f' M{cx+dx*tip},{cy+dy*tip} L{bx-dy*size:.1f},{by+dx*size:.1f} L{bx+dy*size:.1f},{by-dx*size:.1f} Z'
    return out
PAD = pad(54, 65, 16.5, 5.8, 2) + arrows(54, 65, 13.6, 3)
SCALE = .8  # keeps clear of the edge of round icons
FIRE = [(0, '#FFD35C'), (.45, '#FF8A2B'), (1, '#F0353B')]   # bottom to top
NIGHT = [(0, '#3A1A2B'), (1, '#120B14')]

def stops(colors, xml):
    return ''.join(f'<item android:offset="{o}" android:color="{c}" />' if xml else f'<stop offset="{o}" stop-color="{c}"/>'
                   for o, c in colors)
def vector(body):
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Made by design/make_icon.py -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
            '    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n'
            + body + '</vector>\n')
def path(d, fill):
    head = f'    <path android:fillType="evenOdd" android:pathData="{d}"'
    if fill.startswith('#'): return f'{head} android:fillColor="{fill}" />\n'
    return f'{head}>\n        <aapt:attr name="android:fillColor">{fill}</aapt:attr>\n    </path>\n'
def art(fill):
    return (f'    <group android:pivotX="54" android:pivotY="54" android:scaleX="{SCALE}" android:scaleY="{SCALE}">\n'
            + path(f'{FLAME} {PAD}', fill) + '    </group>\n')

fire = f'<gradient android:type="linear" android:startX="54" android:startY="88" android:endX="54" android:endY="19">{stops(FIRE, True)}</gradient>'
night = f'<gradient android:type="radial" android:centerX="54" android:centerY="62" android:gradientRadius="62">{stops(NIGHT, True)}</gradient>'
(RES / 'drawable/ic_launcher_foreground.xml').write_text(vector(art(fire)))
(RES / 'drawable/ic_flame.xml').write_text(
    vector(path(f'{FLAME} {PAD}', fire).join(('    <group android:translateX="-27" android:translateY="-18">\n', '    </group>\n')))
    .replace('width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108"',
             'width="32dp" android:height="42dp" android:viewportWidth="54" android:viewportHeight="71"'))
(RES / 'drawable/ic_launcher_background.xml').write_text(vector(path('M0,0h108v108h-108z', night)))
(RES / 'drawable/ic_launcher_monochrome.xml').write_text(vector(art('#FFFFFF')))
for name in ('ic_launcher', 'ic_launcher_round'):
    (RES / f'mipmap-anydpi-v26/{name}.xml').write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@drawable/ic_launcher_background" />\n'
        '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n</adaptive-icon>\n')

# The other icons to pick from, see AppIcon in ui/AppLook.kt
def grad(colors, x1=54, y1=88, x2=54, y2=19):
    return f'<gradient android:type="linear" android:startX="{x1}" android:startY="{y1}" android:endX="{x2}" android:endY="{y2}">{stops(colors, True)}</gradient>'
def halo(colors, cx=54, cy=58, r=64):
    return f'<gradient android:type="radial" android:centerX="{cx}" android:centerY="{cy}" android:gradientRadius="{r}">{stops(colors, True)}</gradient>'
def scaled(body, k=SCALE):
    return f'    <group android:pivotX="54" android:pivotY="54" android:scaleX="{k}" android:scaleY="{k}">\n{body}    </group>\n'
def tube(d, color):  # a neon tube: a wide soft glow, the colour, and a white-hot middle
    line = lambda c, w, a: (f'    <path android:pathData="{d}" android:strokeColor="{c}" android:strokeAlpha="{a}" android:strokeWidth="{w}" '
                            'android:strokeLineJoin="round" android:strokeLineCap="round" />\n')
    return line(color, 9, .14) + line(color, 6, .24) + line(color, 3, 1) + line('#FFFFFF', 1, .85)
def rect(x, y, w, h, r): return f'M{x+r},{y} h{w-2*r} a{r},{r} 0 0 1 {r},{r} v{h-2*r} a{r},{r} 0 0 1 -{r},{r} h-{w-2*r} a{r},{r} 0 0 1 -{r},-{r} v-{h-2*r} a{r},{r} 0 0 1 {r},-{r} Z'
def disc(cx, cy, r): return f'M{cx-r},{cy} a{r},{r} 0 1 0 {2*r},0 a{r},{r} 0 1 0 -{2*r},0 Z'
ALL = 'M0,0h108v108h-108z'
SPRITE = ['......r.....', '.....rr.....', '.....rro....', '..r.rroo.r..', '..rrroooorr.', '.rrooooooor.',
          '.rooooyooor.', '.roooyyyoor.', '.rooyyyyoor.', '.rooywywoor.', '..rooyyyor..', '...rrrrrr...']
def sprite(x, y, size, colors):
    out = ''
    for key, color in colors.items():
        d = ' '.join(f'M{x+i*size:.2f},{y+j*size:.2f}h{size}v{size}h-{size}z' for j, row in enumerate(SPRITE) for i, k in enumerate(row) if k == key)
        out += path(d, color)
    return out
grid = ' '.join(f'M{i*6},0h.5v108h-.5z M0,{i*6}h108v.5h-108z' for i in range(18))
body = (path(rect(25, 23, 58, 35, 5), '#1D1530') + path(rect(29, 27, 50, 27, 2), grad([(0, '#FF8A2B'), (.5, '#B8336A'), (1, '#3A1D6E')], y1=54, y2=27))
        + sprite(45, 31, 1.6, {'r': '#F0353B', 'o': '#FF8A2B', 'y': '#FFD35C', 'w': '#2B1006'})
        + path(pad(40, 73, 11, 3.9, 1.4), '#1D1530') + path(disc(63, 77, 5.4), '#1D1530') + path(disc(76, 70, 5.4), '#1D1530')
        + path(disc(63, 76.3, 4.6), '#FF5C6C') + path(disc(76, 69.3, 4.6), '#FFD35C'))
ICONS = {
    'ice': (path(ALL, halo([(0, '#12466B'), (1, '#04101F')])), art(grad([(0, '#F2FFFF'), (.45, '#4FD6FF'), (1, '#2B6CFF')]))),
    'gold': (path(ALL, grad([(0, '#A86E14'), (.35, '#E9B441'), (.55, '#FFF0B8'), (.75, '#E0A32E'), (1, '#9A6210')], 12, 100, 96, 8)),
             art(grad([(0, '#4A2E08'), (1, '#1C1003')]))),
    'neon': (path(ALL, halo([(0, '#3B1060'), (1, '#0D0419')])), scaled(tube(FLAME, '#FF3D9A') + tube(pad(54, 65, 12.5, 4.6, 1.6), '#35E6FF'))),
    'pixel': (path(ALL, '#9CBD0F') + path(grid, '#8CAB0F'), sprite(27, 26, 4.5, {'r': '#0F380F', 'o': '#306130', 'y': '#8CAB0F', 'w': '#0F380F'})),
    'handheld': (path(ALL, grad([(0, '#4E3490'), (1, '#8E6CD8')], y1=100, y2=8)), body),
}
MONO = {'pixel': sprite(27, 26, 4.5, {'r': '#FFFFFF', 'o': '#FFFFFF'}),
        'handheld': path(rect(25, 23, 58, 35, 5) + ' ' + rect(29, 27, 50, 27, 2), '#FFFFFF') + path(pad(40, 73, 11, 3.9, 1.4), '#FFFFFF')
                    + path(disc(63, 77, 5.4), '#FFFFFF') + path(disc(76, 70, 5.4), '#FFFFFF')}
for name, (back, front) in ICONS.items():
    (RES / f'drawable/ic_launcher_{name}_background.xml').write_text(vector(back))
    (RES / f'drawable/ic_launcher_{name}_foreground.xml').write_text(vector(front))
    if name in MONO: (RES / f'drawable/ic_launcher_{name}_monochrome.xml').write_text(vector(MONO[name]))
    mono = f'ic_launcher_{name}_monochrome' if name in MONO else 'ic_launcher_monochrome'
    (RES / f'mipmap-anydpi-v26/ic_launcher_{name}.xml').write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        f'    <background android:drawable="@drawable/ic_launcher_{name}_background" />\n'
        f'    <foreground android:drawable="@drawable/ic_launcher_{name}_foreground" />\n'
        f'    <monochrome android:drawable="@drawable/{mono}" />\n</adaptive-icon>\n')

# What a launcher shows is the middle 72 of the 108 units
(ROOT / 'design/icon.svg').write_text(
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72" width="512" height="512"><defs>'
    f'<linearGradient id="f" gradientUnits="userSpaceOnUse" x1="54" y1="88" x2="54" y2="19">{stops(FIRE, False)}</linearGradient>'
    f'<radialGradient id="n" gradientUnits="userSpaceOnUse" cx="54" cy="62" r="62">{stops(NIGHT, False)}</radialGradient></defs>'
    f'<path fill="url(#n)" d="M0,0h108v108h-108z"/><path transform="translate({54*(1-SCALE):.2f} {54*(1-SCALE):.2f}) scale({SCALE})" fill="url(#f)" fill-rule="evenodd" d="{FLAME} {PAD}"/></svg>\n')
