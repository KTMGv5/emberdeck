#!/usr/bin/env python3
"""Packs the game lists of libretro-database (CC BY-SA 4.0) for the app: games.py <database> <output folder>
One text file per console with "<key><tab><name>" lines. The key is the CRC32 of the game without
any header, or the four-character code that is inside newer games."""
import pathlib, re, subprocess, sys

LISTS = {
    'nes': ['no-intro/Nintendo - Nintendo Entertainment System', 'no-intro/Nintendo - Family Computer Disk System'],
    'snes': ['no-intro/Nintendo - Super Nintendo Entertainment System'],
    'gbc': ['no-intro/Nintendo - Game Boy', 'no-intro/Nintendo - Game Boy Color'],
    'gba': ['no-intro/Nintendo - Game Boy Advance'],
    'nds': ['no-intro/Nintendo - Nintendo DS', 'no-intro/Nintendo - Nintendo DSi'],
    '3ds': ['no-intro/Nintendo - Nintendo 3DS', 'no-intro/Nintendo - Nintendo 3DS (Digital)', 'no-intro/Nintendo - New Nintendo 3DS'],
    'n64': ['no-intro/Nintendo - Nintendo 64'],
    'vb': ['no-intro/Nintendo - Virtual Boy'],
    'pokemini': ['no-intro/Nintendo - Pokemon Mini'],
    'wii': ['redump/Nintendo - Wii', 'redump/Nintendo - GameCube'],
}
BY_SUM, BY_CODE = {'nes', 'snes', 'gbc', 'gba', 'nds', 'n64', 'vb', 'pokemini'}, {'gba', 'nds', '3ds', 'wii'}
SIDE_VERSION = re.compile(r'\((Virtual Console|Switch|Demo|Beta|Proto|Sample|Kiosk|Debug|Preview|Pirate|Unl)\b[^)]*\)|Virtual Console|Switch Online|Preview Disc')

def code(serial):
    part = {'RVL': 1, 'CTR': 2, 'KTR': 2, 'TWL': 2, 'NTR': 2, 'DL': 2}.get(serial.split('-')[0])
    text = serial if part is None else (serial.split('-') + ['', '', ''])[part]
    return text if re.fullmatch(r'[A-Z0-9]{4}', text) else None

database, out = map(pathlib.Path, sys.argv[1:])
out.mkdir(parents=True, exist_ok=True)
for system, lists in LISTS.items():
    lines = {}
    for name in lists:
        text = subprocess.run(['git', 'show', f'HEAD:metadat/{name}.dat'], cwd=database, capture_output=True, check=True).stdout.decode()
        for game in re.findall(r'^game \((.*?)^\)', text, re.S | re.M):
            title = re.search(r'^\tname "(.*)"$', game, re.M)[1]
            rom = re.search(r'rom \( name "(.*?)" size \d+ crc (\w{8})', game)
            serial = re.search(r'^\tserial "(.*?)"', game, re.M)
            # NES games are listed with and without a header; the header differs between copies
            if system in BY_SUM and rom and not (name.endswith('Entertainment System') and system == 'nes' and rom[1].endswith('.nes')):
                key = rom[2].upper()
                if key not in lines or SIDE_VERSION.search(lines[key]) and not SIDE_VERSION.search(title): lines[key] = title
            if system in BY_CODE and serial and (key := code(serial[1])) and not SIDE_VERSION.search(title): lines[key, title] = title
    # A few codes were used for unrelated games, and say nothing then
    american = {}
    for key, title in lines.items():
        if isinstance(key, tuple) and '(USA' in title: american.setdefault(key[0], set()).add(title.split(' (')[0])
    lines = {k: v for k, v in lines.items() if isinstance(k, str) or len(american.get(k[0], ())) < 2}
    rows = sorted({(k if isinstance(k, str) else k[0], v) for k, v in lines.items()})
    (out / f'{system}.txt').write_text('\n'.join('\t'.join(r) for r in rows) + '\n')
    print(f"{system}: {len(rows)} lines, {(out / f'{system}.txt').stat().st_size >> 10} KB")
(out / 'version.txt').write_text(subprocess.run(['git', 'rev-parse', '--short=10', 'HEAD'], cwd=database, capture_output=True, check=True).stdout.decode().strip() + '-2') # raise it when the app should look at all games again
