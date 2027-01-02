<div align="center">

<img src="docs/images/ayano-gold.png" width="144" alt="Ayano, the Typemore mascot">

# Typemore · 文乃输入法

**文，乃输入法。もっと、綴る。**

An Android keyboard for Chinese, English and Japanese, made for foldables and one-handed typing

[![Release](https://img.shields.io/github/v/release/KiriKira/typemore?label=release&color=574E68)](https://github.com/KiriKira/typemore/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/KiriKira/typemore/total?color=574E68)](https://github.com/KiriKira/typemore/releases)
![Android 10+](https://img.shields.io/badge/Android-10%2B-574E68)
[![License](https://img.shields.io/badge/license-GPL--3.0--or--later-574E68)](LICENSE)

[简体中文](README.md) · **English**

<img src="docs/images/split.png" width="800" alt="The split keyboard on an unfolded phone, with Ayano standing on the space bar">

<img src="docs/video/promo.webp" width="800" alt="The Typemore film: typing, gliding, unfolding into two halves, thumb arcs, the touchpad, the number pad, the clipboard, translation, AI tuning and colours">

<sub>The film, without sound · <a href="docs/video/promo.mp4?raw=true">Download it with sound</a> (1.5 minutes, 9 MB, in Chinese)</sub>

</div>

## Features

- **Chinese, Japanese and English, natively.** Type full pinyin, shuangpin or nine-key, drop English words into a pinyin sentence, and get Japanese words without switching: both `qianye` and `chiba` give 千葉. Traditional Chinese has its own dictionary from Taiwanese sources, not converted from simplified, and is typed in pinyin or zhuyin; turn it on in the settings.
- **Made for foldables.** Unfold the phone and the keyboard splits, with candidates above your thumbs. Folded and unfolded each remember their own layout. Specially tuned for the Fold8.
- **Easy with one hand.** One-handed mode works together with glide typing.
- **Yours to shape.** Drag right on the keyboard to change its size, spacing and lettering, or to add keys, and choose the buttons on the toolbar. Pick one colour and the rest of the theme follows.
- **Keys for terminals and notes.** Esc, Ctrl and arrows in Termux, Markdown marks in Obsidian, and each app can remember its own language.
- **Learns how you tap.** Taps on the border between two keys go to the one you usually hit there. Your tap positions, mistyped keys and learned words are there to look at, and stay on the phone.
- **A smarter clipboard.** What you just copied waits in the candidate bar, and links lose their tracking parameters.
- **Find emoji offline.** Tap the search bar in the emoji picker and type in English, Simplified or Traditional Chinese, or Japanese. Tap as many results as you like, or hold one to choose a skin tone.
- **Tuned by AI, decided by you.** A language model looks at your learned words and typing mistakes and proposes changes: words to remove or add, settings to adjust. You tick what you want and can undo it later. Claude Code on your computer can do the same over [MCP](docs/ai-tuning.md).
- **Translate as you type.** Type in your language and the translation appears in the text field, or select some text to have it replaced by its translation. Bring your own API key.
- **Dictionaries built in.** Typing works offline. You can also import dictionaries from Sogou, Rime, Gboard and others, write [your own list of Japanese names to reach from Chinese input](docs/japanese-names.md) (in Chinese), and take them along with your settings to another phone.

| English inside pinyin | Japanese from pinyin | One-handed |
|:---:|:---:|:---:|
| <img src="docs/images/mixed.png" width="260" alt="Typing fayigepdfgeiwo gives 发一个PDF给我"> | <img src="docs/images/japanese.png" width="260" alt="Typing tangjihede gives ドンキ"> | <img src="docs/images/one-handed.png" width="260" alt="The one-handed keyboard on the right, in the silver Ayano theme"> |
| `fayigepdfgeiwo` | `tangjihede` | Flick to switch sides |

| Custom layout | Custom two-handed layout |
|:---:|:---:|
| <img src="docs/images/customize-folded.png" width="260" alt="Adjusting the keyboard on the folded phone, with a row of undo, cursor, copy, paste and send keys added below the letters"> | <img src="docs/images/customize-two-hands.png" width="520" alt="Adjusting the two-handed keyboard on the unfolded phone, with nine function keys added in the middle"> |
| Folded, with a row of extra keys below | Unfolded, with extra keys between your hands |

## Install

1. Download the APK (about 80 MB) from [Releases](https://github.com/KiriKira/typemore/releases/latest). You need Android 10 or later on 64-bit ARM.
2. Open the app and follow the steps to enable the keyboard and switch to it.

The settings are in Chinese for now.

## Privacy

Your clipboard, what the keyboard learns, the debug log (off by default) and crash reports are stored only on your phone. The app goes online only when:

- you translate, or fetch the model list in the translation settings. It connects only to the API you set up.
- you use AI tuning. It sends the learned words you agree to, your mistyped keys and some settings to the API you set up, never what you wrote. You can take out single words first.
- you copy a short link. It asks the link's own site where the link leads. You can turn this off.
- you tap “Check for updates” under About. It asks GitHub.

While “Tune from a computer” is open, one device on the same network that has the token can see the same information. It ends when you leave that page.

After a crash typemore shows you a report, and you decide whether to copy it, post it on GitHub in your browser, or leave it. It says where the app broke, which version it was and what phone you have, never what you typed.

Verification codes work only after you allow them in the system settings, and typemore only looks at notifications from the apps you choose, at first your messaging and email apps. A code stays in memory for 5 minutes and is never saved or uploaded.

## Mascot

<img src="docs/images/ayano-gold.png" width="88" alt="Blonde Ayano"> <img src="docs/images/ayano-silver.png" width="88" alt="Silver-haired Ayano">

Ayano (文乃) comes in blonde and silver. Choose one in the settings and the app icon changes with her. She also hides in the space bar of the split keyboard. See if you can find her.

## Development

- **Engine:** [Ayano](https://github.com/KiriKira/ayano), inspired by Rime and Fcitx5, built in Rust and open to other platforms. It handles pinyin, whole sentences, Japanese conversion, English autocorrect and glide typing.
- **Interface:** drawn from scratch in Kotlin, with no third-party UI library, to save memory.

See the [development guide](docs/development.md) (in Chinese) for building, testing, releasing and the code layout, and [data/README.md](https://github.com/KiriKira/ayano/blob/main/data/README.md) in Ayano (in Chinese) for where the dictionaries come from.

Found a bug or have an idea? Open an [issue](https://github.com/KiriKira/typemore/issues).

## Credits

The dictionaries build on [rime-ice](https://github.com/iDvel/rime-ice), [Moegirlpedia](https://zh.moegirl.org.cn/), [Mozc](https://github.com/google/mozc), [Wikidata](https://www.wikidata.org/) and others. The full list is in [NOTICE](app/src/main/res/raw/notice.txt).

## License

The code is released under [GPL-3.0-or-later](LICENSE). Each dictionary keeps its own license. The anime and manga dictionary `moe.bin` comes from Moegirlpedia (CC BY-NC-SA) and is **for non-commercial use only**. The app works without it.
