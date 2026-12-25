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

<img src="docs/images/split.png" width="800" alt="The split keyboard on a foldable's inner screen, with Ayano standing on the space bar">

</div>

## Features

- **Chinese, Japanese and English, natively.** Type full pinyin, shuangpin or nine-key, drop English words into a pinyin sentence, and get Japanese words without switching: both `qianye` and `chiba` give 千葉.
- **Made for foldables.** The keyboard splits on the inner screen and keeps candidates above your thumbs. Each screen remembers its own layout. Specially tuned for the Fold8.
- **Easy with one hand.** One-handed mode works together with glide typing.
- **Yours to shape.** Drag right on the keyboard to change its size, spacing and lettering, or to add keys. Pick one colour and the rest of the theme follows.
- **A smarter clipboard.** What you just copied waits in the candidate bar, and links lose their tracking parameters.
- **Translate as you type.** Type in your language and the translation appears in the text field. Bring your own API key.
- **Dictionaries built in.** Typing works offline. You can also import dictionaries from Sogou, Rime, Gboard and others.

| Type Chinese, get Japanese | Shop names too | And in sentences |
|:---:|:---:|:---:|
| <img src="docs/images/japanese-place.png" width="260" alt="Typing qianye offers 千葉 first"> | <img src="docs/images/japanese.png" width="260" alt="Typing tangjihede gives ドンキ"> | <img src="docs/images/japanese-sentence.png" width="260" alt="Typing wozaishibuya gives 我在渋谷"> |
| `qianye` → 千葉 | `tangjihede` → ドンキ | `wozaishibuya` → 我在渋谷 |

| Customise it right on the keyboard | The result |
|:---:|:---:|
| <img src="docs/images/customize.png" width="400" alt="Adjusting the keyboard: borders change its size, dots change spacing and lettering, and nine keys were added in the middle"> | <img src="docs/images/customized.png" width="400" alt="The finished split keyboard with undo, cursor, copy, paste and send keys in the middle"> |
| Drag borders to resize, dots for spacing and lettering, tap ＋ to add a key | Undo, cursor, copy, paste and send in the middle |

| English inside pinyin | One-handed |
|:---:|:---:|
| <img src="docs/images/mixed.png" width="260" alt="Typing fayigepdfgeiwo gives 发一个PDF给我"> | <img src="docs/images/one-handed.png" width="260" alt="The one-handed keyboard on the right, in the silver Ayano theme"> |
| `fayigepdfgeiwo` | Flick to switch sides |

## Install

1. Download the APK (about 70 MB) from [Releases](https://github.com/KiriKira/typemore/releases/latest). You need Android 10 or later on 64-bit ARM.
2. Open the app and follow the steps to enable the keyboard and switch to it.

The settings are in Chinese for now.

## Privacy

Your clipboard and what the keyboard learns are stored only on your phone. The app goes online only when:

- you translate, or fetch the model list in the translation settings. It connects only to the API you set up.
- you copy a short link. It asks the link's own site where the link leads. You can turn this off.

## Mascot

<img src="docs/images/ayano-gold.png" width="88" alt="Blonde Ayano"> <img src="docs/images/ayano-silver.png" width="88" alt="Silver-haired Ayano">

Ayano (文乃) comes in blonde and silver. Choose one in the settings and the app icon changes with her. She also hides in the space bar of the split keyboard. See if you can find her.

## Development

- **Engine:** Ayano, inspired by Rime and Fcitx5 and built in Rust. It handles pinyin, whole sentences, Japanese conversion, English autocorrect and glide typing.
- **Interface:** drawn from scratch in Kotlin, with no third-party UI library, to save memory.

See the [development guide](docs/development.md) (in Chinese) for building, testing, releasing and the code layout, and [data/README.md](data/README.md) (in Chinese) for where the dictionaries come from.

Found a bug or have an idea? Open an [issue](https://github.com/KiriKira/typemore/issues).

## Credits

The dictionaries build on [rime-ice](https://github.com/iDvel/rime-ice), [Moegirlpedia](https://zh.moegirl.org.cn/), [Mozc](https://github.com/google/mozc), [Wikidata](https://www.wikidata.org/) and others. The full list is in [NOTICE](app/src/main/assets/NOTICE.txt).

## License

The code is released under [GPL-3.0-or-later](LICENSE). Each dictionary keeps its own license. The anime and manga dictionary `moe.bin` comes from Moegirlpedia (CC BY-NC-SA) and is **for non-commercial use only**. The app works without it.
