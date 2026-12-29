"""Takes the consoles' secret keys out of the fetched sources: strip_keys.py <dolphin|azahar|melonds> <source folder>
A patch would list what it removes, so this is a script. Fails if the sources don't look as expected."""
import pathlib, re, shutil, sys

BYTES = r'\s*(?:0x[0-9a-fA-F]{2},?\s*){16}'
core, src = sys.argv[1], pathlib.Path(sys.argv[2])


def change(path, *edits):
    file = src / path
    text = file.read_text()
    for pattern, new, count in edits:
        text, n = re.subn(pattern, new, text)
        if n != count and new.replace('\\1', '') not in text:
            sys.exit(f'{file}: expected {count} places to change, found {n}')
    if text != file.read_text():
        file.write_text(text)


if core == 'dolphin':
    file = src / 'Source/Core/Core/IOS/IOSC.cpp'
    text = file.read_text()
    if 'UserKeys.h' not in text:
        names = iter(['common', 'common-dev', 'sd', 'korean'])
        text, n = re.subn(r'(ObjectSubType::AES128,\s*)\{\{' + BYTES + r'\}\}', lambda m: f'{m[1]}UserKey("{next(names)}")', text)
        for handle, name in [('COMMON_KEY', 'common'), ('COMMON_KEY', 'common-dev'), ('SD_KEY', 'sd'), ('NEW_COMMON_KEY', 'korean')]:
            if not re.search(rf'HANDLE_{handle}\] = \{{TYPE_SECRET_KEY,\s*ObjectSubType::AES128,\s*UserKey\("{name}"\)', text):
                sys.exit(f'{file}: the {name} key was not where it was expected')
        if n != 4:
            sys.exit(f'{file}: expected 4 keys, found {n}')
        file.write_text(text.replace('#include "Core/IOS/IOSC.h"\n', '#include "Core/IOS/IOSC.h"\n#include "Core/IOS/UserKeys.h"\n', 1))
    target = src / 'Source/Core/Core/IOS/UserKeys.h'
    ours = pathlib.Path(__file__).parent / 'keys/UserKeys.h'
    if not target.exists() or target.read_bytes() != ours.read_bytes():
        shutil.copy(ours, target)
    change('Source/Core/Core/Boot/DolReader.cpp', (r'(vwii_ancast_(?:retail|dev)_key\[0x10\] = )\{' + BYTES + r'\}', r'\1{}', 2))
elif core == 'azahar':
    # Built with ENABLE_BUILTIN_KEYBLOB=OFF, which never includes it
    (src / 'src/core/hw/default_keys.h').unlink(missing_ok=True)
elif core == 'melonds':
    # For the DSi's home screen. The core looks for it in the player's own files instead, see boot2.hpp
    change('src/DSi.cpp', (r'(boot2key\[16\] = )\{' + BYTES + r'\}', r'\1{}', 1))
