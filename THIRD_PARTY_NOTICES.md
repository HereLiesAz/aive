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
everything else, mapped in `AzphaltFonts`, with its serif axis (`SERF`) at 100 throughout. It is a Modified Version of Jost (with `c`, `e` and `s` derived from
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

Design reference: HG2Gui (github.com/HereLiesAz/HG2Gui, GPL-3.0, same author). No HG2Gui source is included in The Aive; only facts (release tag, URLs, hashes, package names, version pins) were reused, and the code is written separately. The bundled programs below are GPL/LGPL; they ship as separate executables in the APK's native libraries and are not linked into The Aive.

| Component | Source | Licence | How it reaches the user |
|---|---|---|---|
| proot 5.1.107 (Termux build, with its loader) | packages.termux.dev, `proot_5.1.107.107_aarch64.deb`, SHA-256 `5436ecca...6beb3` | GPL-2.0-or-later | bundled in the GitHub-release APK only, not in the Google Play bundle (`libproot.so`, `libproot-loader.so`), fetched at build time by `androidApp/build.gradle.kts` |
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
| Qwen2.5-0.5B-Instruct merged with the app-integration adapter, as a LiteRT-LM `.litertlm` file (this repository's `app-integration-v1` release, pinned by size and SHA-256) | Small tasks and app integration on this device | Apache License 2.0; changed from the base model by fine-tuning |
| Liquid AI LFM3-1.7B as a LiteRT-LM `.litertlm` file (litert-community, offered in the Store, pinned by commit, size and SHA-256) | A creature's mind on this device | LFM Open License v1.0: not licensed for commercial use by an organization with annual revenue of 10 million US dollars or more |
| Liquid AI LFM3-VL-2B as a LiteRT-LM `.litertlm` file (litert-community, offered in the Store, pinned by commit, size and SHA-256) | A creature's mind on this device that can read an image | LFM Open License v1.0, as above |
| MiniLM sentence-embedding model (Association Linker) | Memory associations and summary embeddings | Apache License 2.0 (upstream: `sentence-transformers/all-MiniLM-L6-v2`) |

## Blood language guide (fetched at build time)

The app carries the agent guide of [Blood](https://github.com/anomalyco/blood) (`skills/blood/` of its `dev` branch), unchanged except that `SKILL.md` is named `GUIDE.md`. MIT licence, Copyright (c) 2026 Anomaly. The licence text is packed beside it (`blood/LICENSE.md`).

## Programs fetched at run time

llama.cpp runs a GGUF model from the Store ([Local GGUF](docs/Local-GGUF.md)). A computer that has none downloads the project's official build; the
Android GitHub build installs Termux's package. MIT License, Copyright (c) 2023-2026 The ggml authors; its text comes with the source at
<https://github.com/ggml-org/llama.cpp>.

## Libraries

Gradle dependencies (Kotlin and kotlinx libraries, Compose Multiplatform, Ktor, SQLDelight, ONNX Runtime, LiteRT-LM (Apache-2.0),
DJL Hugging Face tokenizers, Apache Commons Compress, Bouncy Castle, multiplatform-settings, cryptography-kotlin,
kmp-zip, AndroidX) are used under their own licenses, as published with each artifact.

The Android app also links Google Play services' sign-in library (`com.google.android.gms:play-services-auth` and what it pulls in), for
[Google Drive](docs/Google-Drive.md). It is not open source: Google publishes it under the Android Software Development Kit License
(<https://developer.android.com/studio/terms.html>).

The MCP script sandbox (desktop and Android) uses quickjs4j and Endive (`run.endive`), both Apache-2.0; quickjs4j carries
QuickJS (MIT) compiled to WebAssembly with Javy (Apache-2.0). The Android APK leaves out the Endive jars' `THIRD-PARTY.txt`
files, which list those jars' own dependencies on each other (Apache-2.0).

| Library | Where | License |
|---|---|---|
| JGit (`org.eclipse.jgit`) | Desktop, Android | Eclipse Distribution License 1.0 (BSD-3-Clause), text below |
| JNA (`net.java.dev.jna`) | Desktop, Android | Apache-2.0 or LGPL-2.1-or-later; used here under Apache-2.0 |
| JOGL and GlueGen (`org.jogamp`) | Desktop | BSD-2-Clause, text below, with parts under other licenses listed there |
| OkHttp (`com.squareup.okhttp3`, through Ktor) | Android | Apache-2.0 |
| AndroidX WebKit (`androidx.webkit`) | Android | Apache-2.0 |
| Conveyance and `conveyance-h2g2` (HereLiesAz) | Desktop, Android | Apache-2.0 |
| AzNavRail updates (HereLiesAz) | Android | Apache-2.0 |
| `otherwise` (HereLiesAz) | Desktop, Android | MIT, Copyright (c) 2026 HereLiesAz, text under [Rust library](#rust-library-libaive_ffi) |

### JGit

~~~text
This program and the accompanying materials are made available
under the terms of the Eclipse Distribution License v1.0 which
accompanies this distribution, is reproduced below, and is
available at http://www.eclipse.org/org/documents/edl-v10.php

All rights reserved.

Redistribution and use in source and binary forms, with or
without modification, are permitted provided that the following
conditions are met:

- Redistributions of source code must retain the above copyright
  notice, this list of conditions and the following disclaimer.

- Redistributions in binary form must reproduce the above
  copyright notice, this list of conditions and the following
  disclaimer in the documentation and/or other materials provided
  with the distribution.

- Neither the name of the Eclipse Foundation, Inc. nor the
  names of its contributors may be used to endorse or promote
  products derived from this software without specific prior
  written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND
CONTRIBUTORS "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES,
INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES
OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL,
SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT
NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT,
STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF
ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
~~~

### JOGL and GlueGen

JOGL 2009-2024 and GlueGen 2010-2019, JogAmp Community:

~~~text
Copyright 2009-2024 JogAmp Community. All rights reserved.

   Redistribution and use in source and binary forms, with or without modification, are
   permitted provided that the following conditions are met:

      1. Redistributions of source code must retain the above copyright notice, this list of
         conditions and the following disclaimer.

      2. Redistributions in binary form must reproduce the above copyright notice, this list
         of conditions and the following disclaimer in the documentation and/or other materials
         provided with the distribution.

   THIS SOFTWARE IS PROVIDED BY JogAmp Community ``AS IS'' AND ANY EXPRESS OR IMPLIED
   WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND
   FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL JogAmp Community OR
   CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
   CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
   SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON
   ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
   NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF
   ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.

   The views and conclusions contained in the software and documentation are those of the
   authors and should not be interpreted as representing official policies, either expressed
   or implied, of JogAmp Community.
~~~

Both carry code from Sun Microsystems (BSD-3-Clause) and the Apache Software Foundation (Apache-2.0). JOGL also has code from Silicon
Graphics (SGI Free Software License B 2.0), LWJGL and Brian Paul (BSD-3-Clause), and David Schweinsberg (Apache-1.1 and 2.0), headers from
Khronos and NVIDIA, and Ubuntu fonts (Ubuntu Font Licence 1.0). Their notices are in the projects' own files:
[JOGL](https://github.com/JogAmp/jogl/blob/master/LICENSE.txt), [GlueGen](https://github.com/JogAmp/gluegen/blob/master/LICENSE.txt).

### Rust library (`libaive_ffi`)

The app loads one native library built from `rust/crates/aive-ffi`. What is compiled into it, on one platform or another, is listed by
`cargo tree -p aive-ffi -e normal --target all` in `rust/`; exact versions are in `rust/Cargo.lock`. A crate offered under a choice that
includes Apache-2.0 is used under Apache-2.0, the license of this repository, and is not listed one by one. The rest:

**MPL-2.0.** `uniffi`, `uniffi_core`, `uniffi_meta`, `uniffi_pipeline`, unmodified. Source: <https://github.com/mozilla/uniffi-rs>.

**CDLA-Permissive-2.0.** `webpki-root-certs`, `webpki-roots`: Mozilla's list of certificate authorities. Terms: <https://cdla.dev/permissive-2-0/>.

**Public domain.** SQLite, compiled in by `libsqlite3-sys`.

**MIT**

- `aho-corasick`, `memchr`: Copyright (c) 2015 Andrew Gallant
- `bytes`: Copyright (c) 2018 Carl Lerche
- `cargo_metadata`, `winnow`, `zmij`: no copyright line in the package
- `close_fds`: Copyright (c) 2020 cptpcrd
- `fancy-regex`: Copyright 2015 The Fancy Regex Authors.
- `http-body`, `http-body-util`: Copyright (c) 2019-2026 Sean McArthur & Hyper Contributors
- `hyper`: Copyright (c) 2014-2026 Sean McArthur
- `hyper-util`: Copyright (c) 2023-2025 Sean McArthur
- `libsqlite3-sys`, `rusqlite`: Copyright (c) 2014 The rusqlite developers
- `mio`: Copyright (c) 2014 Carl Lerche and other MIO contributors
- `nix`: Copyright (c) 2015 Carl Lerche + nix-rust Authors
- `schannel`: Copyright (c) 2015 steffengy
- `simd-adler32`: Copyright (c) [2021] [Marvin Countryman]
- `slab`: Copyright (c) 2019 Carl Lerche
- `synstructure`: Copyright 2016 Nika Layzell
- `tokio`, `tokio-util`: Copyright (c) Tokio Contributors
- `tower`, `tower-layer`, `tower-service`: Copyright (c) 2019 Tower Contributors
- `tower-http`: Copyright (c) 2019-2021 Tower Contributors
- `tracing`, `tracing-core`: Copyright (c) 2019 Tokio Contributors
- `try-lock`: Copyright (c) 2018-2023 Sean McArthur; Copyright (c) 2016 Alex Crichton
- `want`: Copyright (c) 2018-2019 Sean McArthur

~~~text
Permission is hereby granted, free of charge, to any
person obtaining a copy of this software and associated
documentation files (the "Software"), to deal in the
Software without restriction, including without
limitation the rights to use, copy, modify, merge,
publish, distribute, sublicense, and/or sell copies of
the Software, and to permit persons to whom the Software
is furnished to do so, subject to the following
conditions:

The above copyright notice and this permission notice
shall be included in all copies or substantial portions
of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF
ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED
TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A
PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT
SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY
CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION
OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER
DEALINGS IN THE SOFTWARE.
~~~

**ISC**

- `rustls-webpki`: Copyright 2015 Brian Smith.
- `untrusted`: Copyright 2015-2016 Brian Smith.

~~~text
Permission to use, copy, modify, and/or distribute this software for any
purpose with or without fee is hereby granted, provided that the above
copyright notice and this permission notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHORS DISCLAIM ALL WARRANTIES
WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHORS BE LIABLE FOR
ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
~~~

**BSD-3-Clause**

- `subtle`: Copyright (c) 2016-2017 Isis Agora Lovecruft, Henry de Valence. All rights reserved.; Copyright (c) 2016-2024 Isis Agora Lovecruft. All rights reserved.

~~~text
Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are
met:

1. Redistributions of source code must retain the above copyright
notice, this list of conditions and the following disclaimer.

2. Redistributions in binary form must reproduce the above copyright
notice, this list of conditions and the following disclaimer in the
documentation and/or other materials provided with the distribution.

3. Neither the name of the copyright holder nor the names of its
contributors may be used to endorse or promote products derived from
this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS
IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED
TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A
PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT
HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL,
SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED
TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
~~~

**Unicode License v3**

- `icu_collections`, `icu_locale_core`, `icu_normalizer`, `icu_normalizer_data`, `icu_properties`, `icu_properties_data`, `icu_provider`, `litemap`, `potential_utf`, `tinystr`, `writeable`, `yoke`, `zerofrom`, `zerotrie`, `zerovec`: Copyright © 2020-2024 Unicode, Inc.
- `unicode-ident`: Copyright © 1991-2023 Unicode, Inc.

~~~text
UNICODE LICENSE V3

COPYRIGHT AND PERMISSION NOTICE

Copyright © 2020-2024 Unicode, Inc.

NOTICE TO USER: Carefully read the following legal agreement. BY
DOWNLOADING, INSTALLING, COPYING OR OTHERWISE USING DATA FILES, AND/OR
SOFTWARE, YOU UNEQUIVOCALLY ACCEPT, AND AGREE TO BE BOUND BY, ALL OF THE
TERMS AND CONDITIONS OF THIS AGREEMENT. IF YOU DO NOT AGREE, DO NOT
DOWNLOAD, INSTALL, COPY, DISTRIBUTE OR USE THE DATA FILES OR SOFTWARE.

Permission is hereby granted, free of charge, to any person obtaining a
copy of data files and any associated documentation (the "Data Files") or
software and any associated documentation (the "Software") to deal in the
Data Files or Software without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, and/or sell
copies of the Data Files or Software, and to permit persons to whom the
Data Files or Software are furnished to do so, provided that either (a)
this copyright and permission notice appear with all copies of the Data
Files or Software, or (b) this copyright and permission notice appear in
associated Documentation.

THE DATA FILES AND SOFTWARE ARE PROVIDED "AS IS", WITHOUT WARRANTY OF ANY
KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT OF
THIRD PARTY RIGHTS.

IN NO EVENT SHALL THE COPYRIGHT HOLDER OR HOLDERS INCLUDED IN THIS NOTICE
BE LIABLE FOR ANY CLAIM, OR ANY SPECIAL INDIRECT OR CONSEQUENTIAL DAMAGES,
OR ANY DAMAGES WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS,
WHETHER IN AN ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION,
ARISING OUT OF OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THE DATA
FILES OR SOFTWARE.

Except as contained in this notice, the name of a copyright holder shall
not be used in advertising or otherwise to promote the sale, use or other
dealings in these Data Files or Software without prior written
authorization of the copyright holder.

SPDX-License-Identifier: Unicode-3.0

—

Portions of ICU4X may have been adapted from ICU4C and/or ICU4J.
ICU 1.8.1 to ICU 57.1 © 1995-2016 International Business Machines Corporation and others.
~~~

**Zlib**

- `foldhash`: Copyright (c) 2024 Orson Peters

~~~text
This software is provided 'as-is', without any express or implied warranty. In
no event will the authors be held liable for any damages arising from the use of
this software.

Permission is granted to anyone to use this software for any purpose, including
commercial applications, and to alter it and redistribute it freely, subject to
the following restrictions:

1. The origin of this software must not be misrepresented; you must not claim
    that you wrote the original software. If you use this software in a product,
    an acknowledgment in the product documentation would be appreciated but is
    not required.

2. Altered source versions must be plainly marked as such, and must not be
    misrepresented as being the original software.

3. This notice may not be removed or altered from any source distribution.
~~~
