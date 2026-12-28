#!/usr/bin/env python3
"""Packs the cheat codes of libretro-database (CC BY-SA 4.0) for the app: cheats.py <database> <output folder>
One zip per console. names.txt lists the games; each game is a file named by its line number, holding
"<description><tab><code>" lines."""
import html, pathlib, re, sys, zipfile

SYSTEMS = {
    'nes': ['Nintendo Entertainment System', 'Family Computer Disk System'],
    'snes': ['Super Nintendo Entertainment System'],
    'gbc': ['Game Boy', 'Game Boy Color'],
    'gba': ['Game Boy Advance'],
    'nds': ['Nintendo DS'],
    'n64': ['Nintendo 64'],
}
FIELD = re.compile(r'^cheat(\d+)_(desc|code)\s*=\s*"?(.*?)"?\s*$', re.M)

def is_hack(name):
    """Fan-made games are named after the original, with their own name in a second bracket."""
    return any(' - ' in tag or re.search(r'\bv\d|Hack|Edition|\d{8}', tag) for tag in re.findall(r'\((.*?)\)(?=[ .]|$)', name)[1:])

def cheats(path):
    found = {}
    for n, key, value in FIELD.findall(path.read_text('utf-8', 'replace').replace('\r', '')):
        found.setdefault(int(n), {})[key] = ' '.join(html.unescape(value.replace('\\"', '"')).split())
    # Entries without a code are headings, or need RetroArch's own way of searching memory
    # ("master", "folder"). Question marks stand for a number to fill in, but for the NES's "address?old value:new value".
    def usable(code): return re.fullmatch(r'[0-9A-Za-z:+\- ,;.]{6,}', re.sub(r'\b([0-9A-Fa-f]{4})\?(?=[0-9A-Fa-f]{2}:)', r'\1', code)) and re.search(r'[+:\-]|\d|^[A-Z]{6,8}$', code)
    return [f"{c.get('desc') or 'Unnamed'}\t{c['code']}" for _, c in sorted(found.items()) if usable(c.get('code', '')) and 'master' not in c['code'].lower()]

database, out = map(pathlib.Path, sys.argv[1:])
out.mkdir(parents=True, exist_ok=True)
for system, folders in SYSTEMS.items():
    games = {}
    for folder in folders:
        for path in sorted((database / 'cht' / f'Nintendo - {folder}').glob('*.cht')):
            if not is_hack(path.stem) and (lines := cheats(path)):
                games.setdefault(path.stem, []).extend(l for l in lines if l not in games.get(path.stem, []))
    with zipfile.ZipFile(out / f'{system}.zip', 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        def add(name, text): z.writestr(zipfile.ZipInfo(name), text.encode(), zipfile.ZIP_DEFLATED, 9)
        add('names.txt', '\n'.join(games))
        for i, lines in enumerate(games.values()): add(str(i), '\n'.join(lines))
    print(f"{system}: {len(games)} games, {sum(map(len, games.values()))} codes, {(out / f'{system}.zip').stat().st_size >> 10} KB")
