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
# What a launcher shows is the middle 72 of the 108 units
(ROOT / 'design/icon.svg').write_text(
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72" width="512" height="512"><defs>'
    f'<linearGradient id="f" gradientUnits="userSpaceOnUse" x1="54" y1="88" x2="54" y2="19">{stops(FIRE, False)}</linearGradient>'
    f'<radialGradient id="n" gradientUnits="userSpaceOnUse" cx="54" cy="62" r="62">{stops(NIGHT, False)}</radialGradient></defs>'
    f'<path fill="url(#n)" d="M0,0h108v108h-108z"/><path transform="translate({54*(1-SCALE):.2f} {54*(1-SCALE):.2f}) scale({SCALE})" fill="url(#f)" fill-rule="evenodd" d="{FLAME} {PAD}"/></svg>\n')
