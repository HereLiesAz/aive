# Third-party notices

The Aive is licensed under the Apache License, Version 2.0 (`LICENSE`, `NOTICE`). The components below
keep their own licenses; see `LICENSING` for the layout.

## WordNet

Bundled, repacked by `tools/memory_lexicon`, as `shared/src/commonMain/composeResources/files/aive-wordnet-v1.txt.gz`
(the notice below is also embedded in that file). Used by the built-in memory clerks, contrast
detection and tag keywords. The data is WordNet 3.1; its files carry the 3.0 notice.

~~~
WordNet Release 3.0

This software and database is being provided to you, the LICENSEE, by
Princeton University under the following license.  By obtaining, using
and/or copying this software and database, you agree that you have
read, understood, and will comply with these terms and conditions.:

Permission to use, copy, modify and distribute this software and
database and its documentation for any purpose and without fee or
royalty is hereby granted, provided that you agree to comply with
the following copyright notice and statements, including the disclaimer,
and that the same appear on ALL copies of the software, database and
documentation, including modifications that you make for internal
use or for distribution.

WordNet 3.0 Copyright 2006 by Princeton University.  All rights reserved.

THIS SOFTWARE AND DATABASE IS PROVIDED "AS IS" AND PRINCETON
UNIVERSITY MAKES NO REPRESENTATIONS OR WARRANTIES, EXPRESS OR
IMPLIED.  BY WAY OF EXAMPLE, BUT NOT LIMITATION, PRINCETON
UNIVERSITY MAKES NO REPRESENTATIONS OR WARRANTIES OF MERCHANT-
ABILITY OR FITNESS FOR ANY PARTICULAR PURPOSE OR THAT THE USE
OF THE LICENSED SOFTWARE, DATABASE OR DOCUMENTATION WILL NOT
INFRINGE ANY THIRD PARTY PATENTS, COPYRIGHTS, TRADEMARKS OR
OTHER RIGHTS.

The name of Princeton University or Princeton may not be used in
advertising or publicity pertaining to distribution of the software
and/or database.  Title to copyright in this software, database and
any associated documentation shall at all times remain with
Princeton University and LICENSEE agrees to preserve same.
~~~

## Universal Dependencies English-EWT

The English Web Treebank of Universal Dependencies
(https://github.com/UniversalDependencies/UD_English-EWT), by its contributors, listed in that repository. Licensed under
Creative Commons Attribution-ShareAlike 4.0 International (https://creativecommons.org/licenses/by-sa/4.0/).

Two files here are made from it and are under the same license, not Apache-2.0:

- `shared/src/commonMain/composeResources/files/aive-pos-tagger-v1.txt.gz`, bundled in the app: the weights of a part-of-speech
  tagger trained on it by `tools/memory_lexicon/train_pos_tagger.py` (changed: only word and tag statistics are kept). The notice is
  also embedded in the file. Used by the built-in memory clerks.
- `tools/memory_lexicon/pos_tagger_golden.tsv`, not bundled: 200 of its test sentences with the tags that tagger gives them.

## Font: Azrienoch

Bundled as `shared/src/commonMain/composeResources/font/azrienoch_vf.ttf`, the variable build from
https://github.com/HereLiesAz/azrienoch (release `1.2`, version 1.2.0, commit `672a5575ff869e761597b32f0e35c73911c16ec1`,
`fonts/variable/Azrienoch-VF.ttf`, unmodified; SHA-256 `1932c8156fb65aee5c0ca05cb229ec78ee4f487240034c84595b359fdb8f46b4`), for titles and
everything else, mapped in `AzphaltType`, with its serif axis (`SERF`) at 100 throughout. It is a Modified Version of Jost (with `c`, `e` and `s` derived from
Arimo), licensed under the SIL Open Font License, Version 1.1; the font is not sold on its own.

~~~
Copyright 2020 The Jost Project Authors (https://github.com/indestructible-type)
Copyright 2020 The Arimo Project Authors (https://github.com/googlefonts/arimo)
Copyright 2026 The Azrienoch Project Authors

This Font Software is licensed under the SIL Open Font License, Version 1.1.
This license is copied below, and is also available with a FAQ at:
https://scripts.sil.org/OFL


-----------------------------------------------------------
SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007
-----------------------------------------------------------

PREAMBLE
The goals of the Open Font License (OFL) are to stimulate worldwide
development of collaborative font projects, to support the font creation
efforts of academic and linguistic communities, and to provide a free and
open framework in which fonts may be shared and improved in partnership
with others.

The OFL allows the licensed fonts to be used, studied, modified and
redistributed freely as long as they are not sold by themselves. The
fonts, including any derivative works, can be bundled, embedded, 
redistributed and/or sold with any software provided that any reserved
names are not used by derivative works. The fonts and derivatives,
however, cannot be released under any other type of license. The
requirement for fonts to remain under this license does not apply
to any document created using the fonts or their derivatives.

DEFINITIONS
"Font Software" refers to the set of files released by the Copyright
Holder(s) under this license and clearly marked as such. This may
include source files, build scripts and documentation.

"Reserved Font Name" refers to any names specified as such after the
copyright statement(s).

"Original Version" refers to the collection of Font Software components as
distributed by the Copyright Holder(s).

"Modified Version" refers to any derivative made by adding to, deleting,
or substituting -- in part or in whole -- any of the components of the
Original Version, by changing formats or by porting the Font Software to a
new environment.

"Author" refers to any designer, engineer, programmer, technical
writer or other person who contributed to the Font Software.

PERMISSION & CONDITIONS
Permission is hereby granted, free of charge, to any person obtaining
a copy of the Font Software, to use, study, copy, merge, embed, modify,
redistribute, and sell modified and unmodified copies of the Font
Software, subject to the following conditions:

1) Neither the Font Software nor any of its individual components,
in Original or Modified Versions, may be sold by itself.

2) Original or Modified Versions of the Font Software may be bundled,
redistributed and/or sold with any software, provided that each copy
contains the above copyright notice and this license. These can be
included either as stand-alone text files, human-readable headers or
in the appropriate machine-readable metadata fields within text or
binary files as long as those fields can be easily viewed by the user.

3) No Modified Version of the Font Software may use the Reserved Font
Name(s) unless explicit written permission is granted by the corresponding
Copyright Holder. This restriction only applies to the primary font name as
presented to the users.

4) The name(s) of the Copyright Holder(s) or the Author(s) of the Font
Software shall not be used to promote, endorse or advertise any
Modified Version, except to acknowledge the contribution(s) of the
Copyright Holder(s) and the Author(s) or with their explicit written
permission.

5) The Font Software, modified or unmodified, in part or in whole,
must be distributed entirely under this license, and must not be
distributed under any other license. The requirement for fonts to
remain under this license does not apply to any document created
using the Font Software.

TERMINATION
This license becomes null and void if any of the above conditions are
not met.

DISCLAIMER
THE FONT SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO ANY WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT
OF COPYRIGHT, PATENT, TRADEMARK, OR OTHER RIGHT. IN NO EVENT SHALL THE
COPYRIGHT HOLDER BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
INCLUDING ANY GENERAL, SPECIAL, INDIRECT, INCIDENTAL, OR CONSEQUENTIAL
DAMAGES, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
FROM, OUT OF THE USE OR INABILITY TO USE THE FONT SOFTWARE OR FROM
OTHER DEALINGS IN THE FONT SOFTWARE.
~~~

## Linux runtime for CLI agents on Android (proot, fetched at build time; Termux bootstrap, downloaded at run time)

Design reference: HG2Gui (github.com/HereLiesAz/HG2Gui, GPL-3.0, same author). No HG2Gui source is included in The Aive; only facts (release tag, URLs, hashes, package names, version pins) were reused, and the code is written separately. **Licensing question for the owner:** the bundled programs below are GPL/LGPL; they ship as separate executables in the APK's native libraries and are not linked into The Aive, but whether that is acceptable for each distribution is the owner's decision.

| Component | Source | Licence | How it reaches the user |
|---|---|---|---|
| proot 5.1.107 (Termux build, with its loader) | packages.termux.dev, `proot_5.1.107.106_aarch64.deb`, SHA-256 `0ac16044...c5fa` | GPL-2.0-or-later | bundled in the GitHub-release APK only, not in the Google Play bundle (`libproot.so`, `libproot-loader.so`), fetched at build time by `androidApp/build.gradle.kts` |
| libtalloc 2.6.0 | `libtalloc_2.6.0_aarch64.deb`, SHA-256 `9e1a28cc...d753d` | LGPL-3.0-or-later | bundled (`libtalloc.so`) |
| libandroid-shmem 0.7 | `libandroid-shmem_0.7_aarch64.deb`, SHA-256 `0da3a24d...7ff6` | BSD-3-Clause | bundled |
| Termux bootstrap `bootstrap-2026.08.16-r1+apt.android-7` (aarch64) and the Termux packages installed from it (bash, coreutils, apt, dpkg, git, node, ...) | github.com/termux/termux-packages releases; packages.termux.dev | GPL and others, per package | **downloaded at run time**, SHA-256 `ed83429f...e8f0`; not bundled |
| The vendors' CLIs (npm or Termux packages) | npm registry / Termux repository | each vendor's own terms | downloaded when the keeper presses Install |

The corresponding source of the bundled proot, libtalloc and libandroid-shmem is available from the Termux package repository (termux-packages, `packages/proot`, `packages/libtalloc`, `packages/libandroid-shmem`) and upstream (proot-me/proot, samba-team/talloc).

## Model weights (downloaded at run time, not bundled)

| Model | Used for | License |
|---|---|---|
| Qwen/Qwen2.5-0.5B-Instruct and the orchestration LoRA adapters trained on it | Orchestration utilities | Apache License 2.0 (base model) |
| Qwen2.5-0.5B-Instruct as a LiteRT-LM `.task` bundle (litert-community, pinned by SHA-256) | Small tasks on this device | Apache License 2.0 |
| Liquid AI LFM3-1.7B as a LiteRT-LM `.litertlm` file (litert-community, offered in the Store, pinned by commit, size and SHA-256) | A creature's mind on this device | LFM Open License v1.0: not licensed for commercial use by an organization with annual revenue of 10 million US dollars or more |
| Liquid AI LFM3-VL-2B as a LiteRT-LM `.litertlm` file (litert-community, offered in the Store, pinned by commit, size and SHA-256) | A creature's mind on this device that can read an image | LFM Open License v1.0, as above |
| MiniLM sentence-embedding model (Association Linker) | Memory associations and summary embeddings | Apache License 2.0 (upstream: `sentence-transformers/all-MiniLM-L6-v2`) |

## Libraries

Gradle dependencies (Kotlin and kotlinx libraries, Compose Multiplatform, Ktor, SQLDelight, ONNX Runtime, LiteRT-LM (Apache-2.0),
DJL Hugging Face tokenizers, Apache Commons Compress, Bouncy Castle, multiplatform-settings, cryptography-kotlin,
kmp-zip, AndroidX) are used under their own licenses, as published with each artifact.

The MCP script sandbox (desktop and Android) uses quickjs4j and Endive (`run.endive`), both Apache-2.0; quickjs4j carries
QuickJS (MIT) compiled to WebAssembly with Javy (Apache-2.0). The Android APK leaves out the Endive jars' `THIRD-PARTY.txt`
files, which list those jars' own dependencies on each other (Apache-2.0).
