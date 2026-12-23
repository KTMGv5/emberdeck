#!/usr/bin/env python3
"""Scores cores on the test games in mGBA's source, whose reference pictures show correct behaviour.
  cores/accuracy.py <gb|gba> <core.so for this PC> [core.so ...]
Needs build/bench-host. Colours may differ between cores, so only the shapes are compared: each colour of one
picture must stand for exactly one colour of the other."""
import os, subprocess, sys, tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from PIL import Image

HERE = Path(__file__).resolve().parent
SUITE = HERE / 'src/mgba/cinema'
FRAMES, EVERY = 2400, 100

def same(a, b):
    if a.size != b.size: return False
    pairs = set(zip(a.getdata(), b.getdata()))
    return len(pairs) == len({p for p, _ in pairs}) == len({q for _, q in pairs})

def passes(job):
    core, rom, want = job
    want = Image.open(want).convert('RGB')
    with tempfile.TemporaryDirectory() as tmp:
        env = dict(os.environ, NOHASH='1', NOINPUT='1', DUMP=tmp + '/', DUMPEVERY=str(EVERY))
        try:
            subprocess.run([HERE / 'build/bench-host', core, rom, str(FRAMES)], env=env, cwd=tmp, timeout=60,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        except subprocess.TimeoutExpired:
            return False
        return any(same(Image.open(p).convert('RGB'), want) for p in Path(tmp).glob('*.ppm'))

system, cores = sys.argv[1], [os.path.abspath(c) for c in sys.argv[2:]]
tests = []
for rom in sorted((SUITE / system).rglob('test.*')):
    shots = sorted(rom.parent.glob('baseline_*.png'))
    if rom.suffix in ('.gb', '.gbc', '.gba') and shots and len(Image.open(shots[-1]).convert('RGB').getcolors()) > 1:
        tests.append((rom, shots[-1]))
with ThreadPoolExecutor(max(1, os.cpu_count() // 2)) as pool:
    results = {c: list(pool.map(passes, [(c, *t) for t in tests])) for c in cores}
groups = sorted({t[0].relative_to(SUITE).parts[1] for t in tests})
for c in cores:
    print(f'{Path(c).name}: {sum(results[c])} of {len(tests)}  ' + '  '.join(
        '%s %d/%d' % (g, sum(r for r, t in zip(results[c], tests) if t[0].relative_to(SUITE).parts[1] == g),
                      sum(t[0].relative_to(SUITE).parts[1] == g for t in tests)) for g in groups))
if os.getenv('VERBOSE'):
    for i, t in enumerate(tests):
        print(''.join('.' if results[c][i] else 'X' for c in cores), t[0].relative_to(SUITE).parent)
