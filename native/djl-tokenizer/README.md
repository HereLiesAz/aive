# djl-tokenizer

Android build of the JNI library behind `ai.djl.huggingface:tokenizers`, loaded by DJL as
`libdjl_tokenizer.so`.

DJL's prebuilt `ai.djl.android:tokenizer-native` (latest 0.33.0) is linked with 4 KB ELF
alignment, which Google Play rejects for Android 15+ 16 KB-page devices. This crate vendors the
tokenizer JNI surface from [deepjavalibrary/djl](https://github.com/deepjavalibrary/djl) v0.38.0
(`extensions/tokenizers/rust/src/lib.rs`, Apache-2.0), without the Candle engine modules. The Java
library in `gradle/libs.versions.toml` is 0.41.0: the upstream `lib.rs` and `TokenizersLibrary.java` (32 native declarations) are the same in both. `androidApp`
builds it with `cargo ndk` and 16 KB page alignment.

Upgrading: when `djl` in `gradle/libs.versions.toml` changes, compare `lib.rs` and
`TokenizersLibrary.java` between the vendored tag and the new one, and re-vendor if either changed.
`Cargo.toml` does not follow upstream's crate versions: this port is on `jni` 0.22.
