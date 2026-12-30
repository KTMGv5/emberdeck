# Emberdeck

An Android app for playing your own classic console and handheld games, in one library.

<p>
<img src="docs/web/readme-play.webp" width="240" alt="A city building game with touch controls below it">
<img src="docs/web/readme-games.webp" width="240" alt="The library with four games">
<img src="docs/web/readme-skins.webp" width="240" alt="Six button skins: See-through, Walnut, Neon, Gold, Carbon and Galaxy">
</p>

**No games or BIOS files are included.** Only use files you have the right to use.

## What it does

- Plays NES, SNES, N64, GB, GBC, GBA, DS, 3DS, GameCube, Wii, Virtual Boy and Pokémon Mini games, and Game & Watch simulators (MGW files)
- Finds games in a folder you choose and recognises them by their content, whatever the files are called
- Touch controls for each system, upright and sideways, that you can move, resize, line up on a grid and make see-through
- An AB button that presses both at once, and a D-pad made for quick changes of direction
- Controllers: the touch controls hide when one connects, and you choose what each button does
- Six themes, six app icons, and eight skins that turn the whole screen into the console
- Draws with OpenGL, or with Vulkan if you choose it for a console. That can be faster in 3DS, GameCube and Wii games, but is still being tested. 3DS effects are then prepared in the background, so the game doesn't stop for them. N64 only uses OpenGL
- Save states (not for Game & Watch), rewind, fast forward from 1½× to as fast as the phone can, slow motion, screen filters, and cheats for the version of the game you have
- Patches: makes a changed copy of a game from an IPS, UPS, BPS or xdelta file
- Big screen: a second screen shows only the game, and a Chromecast mirrors the phone
- Backs up saves to your games folder
- Box art for your games if you want it, or a picture of your own
- Optional [RetroAchievements](https://retroachievements.org)
- Talk or blow into your phone's microphone in DS and 3DS games. Emberdeck only asks for it when you press MIC
- Take pictures with your phone's cameras in DSi games. Emberdeck only asks for them when a game turns one on
- Tilt and swing your phone in Wii and 3DS games
- Starts the home screen of the DS and DSi with the files of your own console, with PictoChat between linked phones
- A small shop with free homebrew games, all open source and straight from their makers. The DSi Shop on the DSi home screen opens it too. Not in the Google Play version
- Online play in DS games through servers run by fans, with a choice of server. Tells you when a game goes online
- Nearly every option of the cores under All options, with a search, for a whole console or only one game
- One game can have its own screen filter, 3D detail and other settings
- Can show how fast a game runs and how many frames came late
- The lights in the hinge of the DS and 3DS do what the game makes them do, like blink while it uses wireless, and are dark when nothing happens
- Changes discs in GameCube games that have more than one
- The GitHub version can tell you when a new one is out, if you want
- Link cable for GBA, GB and GBC games, between two phones over Wi-Fi or Bluetooth, and local wireless for DS games with up to eight phones and for 3DS games over Wi-Fi
- 3DS games can also join the rooms of the desktop version of Azahar, to play with more people or over the internet. A list shows rooms that are open to everyone
- No ads and no tracking, see the [privacy policy](https://ktmgv5.github.io/emberdeck/privacy.html)

It needs Android 8 or newer. 3DS, GameCube and Wii games need a fast phone.

## Keys

Emberdeck comes without the decryption keys of any console, and doesn't help you find them.

- **Wii:** encrypted games (ISO, WBFS, WAD) need the key of your own Wii. It's in the `keys.bin` that BootMii saves when it backs up the console. Add it under Settings, Cores, BIOS & keys.
- **3DS:** decrypted games play without keys. Encrypted ones don't work.
- **DS and DSi home screens:** they need the BIOS and firmware of your own console, and the DSi's also a backup of its storage. Add them under Settings, Cores, BIOS & keys.
- **All others:** no keys needed.

## Download

Get the beta from the [releases page](https://github.com/KTMGv5/emberdeck/releases). Open the APK on your phone and allow your browser to install apps when Android asks. New versions have to be downloaded by hand.

It is the GitHub version below, so it fits next to the Google Play version and a full version you build yourself.

## Building

You need Linux, JDK 17 or newer, Python 3, and the Android SDK with platform 36, CMake 3.22.1 and NDK 27.2.12479018. Put the SDK's location in `local.properties`:

```
sdk.dir=/home/you/Android/Sdk
```

Then build the emulator cores and the app:

```
cores/build.sh fetch            # the sources, several GB
cores/build.sh cheats           # cheat codes and the list of known games
cores/build.sh all arm64-v8a    # for phones; x86_64 is for the Android emulator
./dev build
```

The app is then in `app/build/outputs/apk/full/debug`. You can leave out the cores: the full version can also download them.

There are three versions:

| Version | Build | What's different |
| --- | --- | --- |
| Full | `./dev build` | all cores, and can download or import others |
| GitHub | `FLAVOR=github ./dev build` | without Snes9x and Gambatte, and without core downloads |
| Google Play | `FLAVOR=play ./dev build` | like GitHub, but without 3DS, Wii and box art downloads. GameCube stays. |

`./dev` lists the other commands, such as `./dev test`.

## How it is made

- `app/src/main/java`: the app, in Kotlin
- `app/src/main/cpp`: runs the cores through the [libretro](https://www.libretro.com) interface, with OpenGL ES or Vulkan
- `cores`: exact versions of the cores, our changes to them, and the build script, which also takes out built-in console keys (`strip_keys.py`)
- `docs`: the website and the privacy policy

## Licence

Emberdeck's own code is free software under the [GNU General Public License v3](LICENSE), without any warranty.

It builds on the work of others, which keeps its own licence. The exact versions are in [`cores/versions.txt`](cores/versions.txt) and our changes in [`cores/patches`](cores/patches).

| Part | For | Licence |
| --- | --- | --- |
| [Nestopia UE](https://github.com/libretro/nestopia) | NES | GPL v2 or later |
| [FCEUmm](https://github.com/libretro/libretro-fceumm) | NES | GPL v2 or later |
| [bsnes](https://github.com/libretro/bsnes-libretro) | SNES | GPL v3 |
| [Snes9x](https://github.com/libretro/snes9x) | SNES | its own, for non-commercial use only |
| [ParaLLEl N64](https://github.com/libretro/parallel-n64), with Glide64 | N64 | GPL v2 or later |
| [SameBoy](https://github.com/libretro/SameBoy) | GB, GBC | MIT |
| [Gambatte](https://github.com/libretro/gambatte-libretro) | GB, GBC | GPL v2 |
| [mGBA](https://github.com/libretro/mgba) | GB, GBC, GBA | MPL 2.0 |
| [gpSP](https://github.com/libretro/gpsp) | GBA | GPL v2 or later |
| [melonDS DS](https://github.com/JesseTG/melonds-ds) | DS | GPL v3 |
| [Azahar](https://github.com/azahar-emu/azahar) | 3DS | GPL v3 or later |
| [Dolphin](https://github.com/libretro/dolphin) | GameCube, Wii | GPL v2 or later |
| [Beetle VB](https://github.com/libretro/beetle-vb-libretro) | Virtual Boy | GPL v2 or later |
| [PokeMini](https://github.com/libretro/PokeMini) | Pokémon Mini | GPL v3 or later |
| [GW](https://github.com/libretro/gw-libretro) | Game & Watch | zlib |
| [rcheevos](https://github.com/RetroAchievements/rcheevos) | achievements | MIT |
| [XZ for Java](https://tukaani.org/xz/java.html) | xdelta patches | 0BSD |
| [libretro database](https://github.com/libretro/libretro-database) | cheat codes, game names | CC BY-SA 4.0 |

The full version can't be sold or used to make money, because Snes9x forbids it. The other two versions leave out Snes9x, and also Gambatte, which is under the GPL v2 only.

The games in the pictures are free: µCity by AntonioND (graphics CC BY-SA 4.0), Tobu Tobu Girl by Tangram Games (graphics CC BY 4.0), and Libbet and the Magic Floor (zlib) and Thwaite (GPL v3) by Damian Yerrick.

## Not affiliated

Emberdeck is independent. It isn't affiliated with, endorsed by or sponsored by Nintendo or any other console maker, nor by the projects above. Console names are only used to say which games work, and belong to their owners.
