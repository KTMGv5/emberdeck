# Google Play store page

Copy these into the Play Console. The pictures are in `graphics/`, made by `design/make_store.py`.

## App name (30)

Emberdeck: Retro Emulator

## Short description (80)

Play your own classic handheld and console games, with saves, cheats and more.

## Full description (4000)

Emberdeck plays the classic games you own, from 8-bit consoles to disc games, in one tidy library. No games are included, so you need your own game files.

GETTING STARTED
Choose a folder and Emberdeck makes a place in it for each console. Copy your games there and they show up by themselves. Games are recognised by their content, so the file names don't matter.

SUPPORTED SYSTEMS
• 8-bit and 16-bit consoles (NES, SNES)
• Handhelds (GB, GBC, GBA)
• Dual-screen handheld (DS)
• Disc console (GameCube)
GameCube games need a fast phone.

MADE FOR TOUCH
• Buttons styled after each system, upright or sideways
• Eight button skins, including one with your own colors
• Roll your thumb on the D-pad to change direction without lifting it
• Bluetooth controllers work too

PLAY YOUR WAY
• Save at any moment, with four slots for each game
• Rewind and fast forward
• Cheat codes
• Screen filters, from sharp pixels to an old TV
• Six themes and six app icons
• Link two phones over Wi-Fi or Bluetooth to race, battle or trade in games with multiplayer (not every system)
• Optional achievements with a free RetroAchievements account
• Give any game a picture of your own

YOUR SAVES ARE SAFE
Emberdeck backs up your saves to your games folder, so you can bring them back on a new phone.

NO ADS, NO TRACKING
Emberdeck is free, has no ads and doesn't track you.

Emberdeck is independent and isn't affiliated with, endorsed by or sponsored by any console maker. System names only say which files are supported. No games or BIOS files are included. Only use files you have the right to use.

## Pictures

| Field | File |
| --- | --- |
| App icon | `graphics/icon.png` |
| Feature graphic | `graphics/feature.png` |
| Phone screenshots, in this order | `graphics/1-play.png` to `graphics/8-save.png` (eight is the most Google allows) |

Only free games are shown, with their credits in the pictures: µCity by AntonioND (graphics CC BY-SA 4.0), Tobu Tobu Girl by Tangram Games (graphics CC BY 4.0), Libbet and the Magic Floor (zlib) and Thwaite (GPL v3) by Damian Yerrick. Keep the credits if the pictures change. Don't use µCity Advance: its art is for non-commercial use only.

## Store settings

- Type: App. Category: Entertainment.
- Price: free, without ads. The description and the privacy policy say so. Snes9x, which forbids commercial use, isn't in this version.
- 3DS and Wii aren't in this version, and it holds no console keys. Don't name them in the listing or in pictures. Box art downloads are left out too, as Google counts game covers as a copyright violation.
- Contact email: emberdeckemu@gmail.com. It is shown to everyone, and is also in the privacy policy.
- Privacy policy: https://ktmgv5.github.io/emberdeck/privacy.html (made from `docs/privacy.html`).

## App content forms

These are suggestions. Read each question as it is worded in the console, since you are the one who confirms the answers.

**Ads:** no.

**App access:** everything works without signing in. Reviewers need a game, so add this note:

> Emberdeck plays game files that the user provides, and includes none. To test it, download the free, open-source game Libbet from https://github.com/pinobatch/libbet/releases (libbet.gb). Open Emberdeck, tap Skip, then Add games, then "Copy one game into the app", and pick the file. Signing in to RetroAchievements is optional and not needed.

**Target audience:** 13 and over. Younger groups bring in Google's rules for children's apps.

**Content rating:** the app itself has no violence, sexual content, gambling or chat, and sells nothing. Link play lets two people play together but has no messages.

**Government, financial and health features:** none.

**Data safety**

| Question | Answer |
| --- | --- |
| Does the app collect or share user data? | Yes. Sending data to someone else's server counts, even though we receive nothing. |
| Personal info: User IDs | Collected, optional, for app functionality (the RetroAchievements name) |
| App activity: App interactions | Collected, optional, for app functionality (the game being played and achievements earned) |
| Shared with others? | No. Google leaves out transfers that the user starts or agrees to, and achievements are off until then. |
| Encrypted in transit? | Yes, for everything sent to a server. Wi-Fi link play goes straight to the other phone without encryption, and sends the phone's model name and game data. |
| Can users create an account in the app? | No. RetroAchievements accounts are made on its website. |
| Can users ask for their data to be deleted? | No. We hold none. RetroAchievements handles its own. |

## Before the first upload

1. The source code has to be public, or offered to everyone who gets the app: Dolphin, bsnes, melonDS DS and others are under the GNU GPL. This already applies to a closed test.
2. The app ID is `com.emberdeck.app`. It can never change after the first upload. The full version has its own, `com.emberdeck.emu`, so both fit on one phone. The GitHub version shares the Play version's ID and key, so one replaces the other and saves stay. Going from GitHub to Play takes 3DS and Wii away.
3. New personal developer accounts need a closed test first: at least 12 testers, opted in for 14 days in a row.
4. When setting up the app, choose to use our own app signing key (`~/Emberdeck-Release-Key`), not one made by Google. Otherwise people with the GitHub beta have to uninstall it first.
5. `./dev release` makes the file to upload: `app/build/outputs/bundle/playRelease/app-play-release.aab`. The GitHub betas used `versionCode` 1 to 3, and Google Play has 4 and 5, so the next upload is 6. Every later upload needs a higher `versionCode` in `app/build.gradle.kts`.
