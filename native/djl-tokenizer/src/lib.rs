// Copyright 2021 Amazon.com, Inc. or its affiliates. All Rights Reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

// Vendored from deepjavalibrary/djl v0.38.0, extensions/tokenizers/rust/src/lib.rs.
// Aive changes: kept only the TokenizersLibrary JNI surface (dropped the Candle engine modules
// and RustLibrary) and made the build Android-only, so the library can be linked with 16 KB
// page alignment. The Java side (ai.djl.huggingface:tokenizers) loads it as
// "djl_tokenizer" on Android.

extern crate tokenizers as tk;

use std::str::FromStr;

use jni::errors::{Error, ThrowRuntimeExAndDefault};
use jni::objects::{
    JClass, JLongArray, JMethodID, JObject, JObjectArray, JString, JValue, ReleaseMode,
};

use jni::sys::{JNI_TRUE, jboolean, jint, jlong, jobjectArray, jsize, jvalue};
use jni::{Env, EnvUnowned, jni_sig, jni_str};
use tk::Offsets;
use tk::Tokenizer;
use tk::models::bpe::BPE;
use tk::tokenizer::{EncodeInput, Encoding};
use tk::utils::padding::{PaddingParams, PaddingStrategy};
use tk::utils::truncation::{TruncationParams, TruncationStrategy};

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_createTokenizer<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    _: JString,
    _: JString,
) -> jlong {
    env.with_env(|env| -> Result<jlong, Error> {
        Ok({
            // Hub downloads are not supported on Android; load tokenizer.json via createTokenizerFromString.
            env.throw("Not supported on Android").unwrap();
            0
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_createTokenizerFromString<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    json: JString,
) -> jlong {
    env.with_env(|env| -> Result<jlong, Error> {
        Ok({
            let data: String = env
                .get_string(&json)
                .expect("Couldn't get java string!")
                .into();

            let tokenizer = Tokenizer::from_str(&data);
            match tokenizer {
                Ok(output) => to_handle(output),
                Err(err) => {
                    env.throw(err.to_string()).unwrap();
                    0
                }
            }
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

// Tokenizer using BPE model
#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_createBpeTokenizer<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    vocabulary: JString,
    merges: JString,
) -> jlong {
    env.with_env(|env| -> Result<jlong, Error> {
        Ok({
            let vocabulary: String = env
                .get_string(&vocabulary)
                .expect("Couldn't get java string!")
                .into();

            let merges: String = env
                .get_string(&merges)
                .expect("Couldn't get java string!")
                .into();

            match BPE::from_file(&vocabulary, &merges).build() {
                Ok(model) => to_handle(Tokenizer::new(model)),
                Err(err) => {
                    env.throw(err.to_string()).unwrap();
                    0
                }
            }
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_deleteTokenizer(
    _: EnvUnowned<'_>,
    _: JObject,
    handle: jlong,
) {
    drop_handle::<Tokenizer>(handle);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_encode<'local>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
    input: JString,
    add_special_tokens: jboolean,
) -> jlong {
    env.with_env(|env| -> Result<jlong, Error> {
        Ok({
            let tokenizer = cast_handle::<Tokenizer>(handle);
            let sequence: String = env
                .get_string(&input)
                .expect("Couldn't get java string!")
                .into();

            let input_sequence = tk::InputSequence::from(sequence);
            let encoded_input = EncodeInput::Single(input_sequence);
            let encoding =
                tokenizer.encode_char_offsets(encoded_input, add_special_tokens == JNI_TRUE);

            match encoding {
                Ok(output) => to_handle(output),
                Err(err) => {
                    env.throw(err.to_string()).unwrap();
                    0
                }
            }
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_encodeDual<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
    text: JString,
    text_pair: JString,
    add_special_tokens: jboolean,
) -> jlong {
    env.with_env(|env| -> Result<jlong, Error> {
        Ok({
            let tokenizer = cast_handle::<Tokenizer>(handle);
            let sequence1: String = env
                .get_string(&text)
                .expect("Couldn't get text string!")
                .into();
            let sequence2: String = env
                .get_string(&text_pair)
                .expect("Couldn't get text_pair string!")
                .into();

            let input_sequence1 = tk::InputSequence::from(sequence1);
            let input_sequence2 = tk::InputSequence::from(sequence2);
            let encoded_input = EncodeInput::Dual(input_sequence1, input_sequence2);
            let encoding =
                tokenizer.encode_char_offsets(encoded_input, add_special_tokens == JNI_TRUE);

            match encoding {
                Ok(output) => to_handle(output),
                Err(err) => {
                    env.throw(err.to_string()).unwrap();
                    0
                }
            }
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_encodeList<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
    inputs: JObjectArray<'local, JString<'local>>,
    add_special_tokens: jboolean,
) -> jlong {
    env.with_env(|env| -> Result<jlong, Error> {
        Ok({
            let tokenizer = cast_handle::<Tokenizer>(handle);
            let len = env.get_array_length(&inputs).unwrap();
            let mut array: Vec<String> = Vec::new();
            for i in 0..len {
                let item = env.get_object_array_element(&inputs, i as usize).unwrap();
                let value: String = env
                    .get_string(&item)
                    .expect("Couldn't get java string!")
                    .into();
                array.push(value);
            }

            let input_sequence = tk::InputSequence::from(array);
            let encoded_input = EncodeInput::from(input_sequence);
            let encoding =
                tokenizer.encode_char_offsets(encoded_input, add_special_tokens == JNI_TRUE);

            match encoding {
                Ok(output) => to_handle(output),
                Err(err) => {
                    env.throw(err.to_string()).unwrap();
                    0
                }
            }
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_batchEncode<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
    inputs: JObjectArray<'local, JString<'local>>,
    add_special_tokens: jboolean,
) -> JLongArray<'local> {
    env.with_env(|env| -> Result<JLongArray<'local>, Error> {
        Ok({
            let tokenizer = cast_handle::<Tokenizer>(handle);
            let len = env.get_array_length(&inputs).unwrap();
            let mut array: Vec<String> = Vec::new();
            for i in 0..len {
                let item = env.get_object_array_element(&inputs, i as usize).unwrap();
                let value: String = env
                    .get_string(&item)
                    .expect("Couldn't get java string!")
                    .into();
                array.push(value);
            }

            let encodings = tokenizer
                .encode_batch_char_offsets(array, add_special_tokens == JNI_TRUE)
                .unwrap();
            let handles = encodings
                .into_iter()
                .map(|c| to_handle(c))
                .collect::<Vec<_>>();

            let size = handles.len() as jsize;
            let ret = env.new_long_array(size as usize).unwrap();
            env.set_long_array_region(&ret, 0, &handles).unwrap();
            ret
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_batchEncodePair<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
    text: JObjectArray<'local, JString<'local>>,
    text_pair: JObjectArray<'local, JString<'local>>,
    add_special_tokens: jboolean,
) -> JLongArray<'local> {
    env.with_env(|env| -> Result<JLongArray<'local>, Error> {
        Ok({
            let tokenizer = cast_handle::<Tokenizer>(handle);
            let len = env.get_array_length(&text).unwrap();
            let mut array: Vec<EncodeInput> = Vec::new();
            for i in 0..len {
                let item1 = env.get_object_array_element(&text, i as usize).unwrap();
                let item2 = env
                    .get_object_array_element(&text_pair, i as usize)
                    .unwrap();
                let sequence1: String = env
                    .get_string(&item1)
                    .expect("Couldn't get text string!")
                    .into();
                let sequence2: String = env
                    .get_string(&item2)
                    .expect("Couldn't get text_pair string!")
                    .into();

                let input_sequence1 = tk::InputSequence::from(sequence1);
                let input_sequence2 = tk::InputSequence::from(sequence2);
                let encoded_input = EncodeInput::Dual(input_sequence1, input_sequence2);
                array.push(encoded_input);
            }

            let encodings = tokenizer
                .encode_batch_char_offsets(array, add_special_tokens == JNI_TRUE)
                .unwrap();
            let handles = encodings
                .into_iter()
                .map(|c| to_handle(c))
                .collect::<Vec<_>>();

            let size = handles.len() as jsize;
            let ret = env.new_long_array(size as usize).unwrap();
            env.set_long_array_region(&ret, 0, &handles).unwrap();
            ret
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_deleteEncoding(
    _: EnvUnowned<'_>,
    _: JObject,
    handle: jlong,
) {
    drop_handle::<Encoding>(handle);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getTokenIds<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
) -> JLongArray<'local> {
    env.with_env(|env| -> Result<JLongArray<'local>, Error> {
        Ok({
            let encoding = cast_handle::<Encoding>(handle);
            let ids = encoding.get_ids();
            let len = ids.len() as jsize;
            let mut long_ids: Vec<jlong> = Vec::new();
            long_ids.reserve(len as usize);
            for i in ids {
                long_ids.push(*i as jlong)
            }

            let array = env.new_long_array(len as usize).unwrap();
            env.set_long_array_region(&array, 0, &long_ids).unwrap();
            array
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getTypeIds<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
) -> JLongArray<'local> {
    env.with_env(|env| -> Result<JLongArray<'local>, Error> {
        Ok({
            let encoding = cast_handle::<Encoding>(handle);
            let type_ids = encoding.get_type_ids();
            let len = type_ids.len() as jsize;
            let mut long_ids: Vec<jlong> = Vec::new();
            for i in type_ids {
                long_ids.push(*i as jlong)
            }

            let array = env.new_long_array(len as usize).unwrap();
            env.set_long_array_region(&array, 0, &long_ids).unwrap();
            array
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getWordIds<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
) -> JLongArray<'local> {
    env.with_env(|env| -> Result<JLongArray<'local>, Error> {
        Ok({
            let encoding = cast_handle::<Encoding>(handle);
            let word_ids = encoding.get_word_ids();
            let len = word_ids.len() as jsize;
            let mut long_ids: Vec<jlong> = Vec::new();
            for i in word_ids {
                if let Some(word_id) = i {
                    long_ids.push(*word_id as jlong)
                } else {
                    long_ids.push(-1)
                }
            }

            let array = env.new_long_array(len as usize).unwrap();
            env.set_long_array_region(&array, 0, &long_ids).unwrap();
            array
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getSequenceIds<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
) -> JLongArray<'local> {
    env.with_env(|env| -> Result<JLongArray<'local>, Error> {
        Ok({
            let encoding = cast_handle::<Encoding>(handle);
            let sequence_ids = encoding.get_sequence_ids();
            let len = sequence_ids.len() as jsize;
            let mut long_ids: Vec<jlong> = Vec::new();
            for i in sequence_ids {
                if let Some(sequence_id) = i {
                    long_ids.push(sequence_id as jlong)
                } else {
                    long_ids.push(-1)
                }
            }

            let array = env.new_long_array(len as usize).unwrap();
            env.set_long_array_region(&array, 0, &long_ids).unwrap();
            array
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getTokens<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
) -> JObjectArray<'local> {
    env.with_env(|env| -> Result<JObjectArray<'local>, Error> {
        Ok({
            let encoding = cast_handle::<Encoding>(handle);
            let tokens = encoding.get_tokens();
            let len = tokens.len() as jsize;

            let array = env
                .new_object_array(len, jni_str!("java/lang/String"), JObject::null())
                .unwrap();
            for (i, token) in tokens.iter().enumerate() {
                let item: JString = env.new_string(&token).unwrap();
                env.set_object_array_element(&array, i, item).unwrap();
            }
            array
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getAttentionMask<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
) -> JLongArray<'local> {
    env.with_env(|env| -> Result<JLongArray<'local>, Error> {
        Ok({
            let encoding = cast_handle::<Encoding>(handle);
            let attention_masks = encoding.get_attention_mask();
            let len = attention_masks.len() as jsize;
            let mut long_ids: Vec<jlong> = Vec::new();
            for i in attention_masks {
                long_ids.push(*i as jlong)
            }

            let array = env.new_long_array(len as usize).unwrap();
            env.set_long_array_region(&array, 0, &long_ids).unwrap();
            array
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getSpecialTokenMask<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
) -> JLongArray<'local> {
    env.with_env(|env| -> Result<JLongArray<'local>, Error> {
        Ok({
            let encoding = cast_handle::<Encoding>(handle);
            let special_token_masks = encoding.get_special_tokens_mask();
            let len = special_token_masks.len() as jsize;
            let mut long_ids: Vec<jlong> = Vec::new();
            for i in special_token_masks {
                long_ids.push(*i as jlong)
            }

            let array = env.new_long_array(len as usize).unwrap();
            env.set_long_array_region(&array, 0, &long_ids).unwrap();
            array
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getTokenCharSpans<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
) -> JObjectArray<'local> {
    env.with_env(|env| -> Result<JObjectArray<'local>, Error> {
        Ok({
            let encoding = cast_handle::<Encoding>(handle);
            let tokens = encoding.get_tokens();
            let len = tokens.len() as jsize;

            let array = env
                .new_object_array(
                    len,
                    jni_str!("ai/djl/huggingface/tokenizers/jni/CharSpan"),
                    JObject::null(),
                )
                .unwrap();
            let class_id = jni_str!("ai/djl/huggingface/tokenizers/jni/CharSpan");
            let method_id = jni_str!("<init>");
            let params = jni_sig!("(II)V");
            let cls: JClass = env.find_class(class_id).unwrap();
            let constructor: JMethodID = env.get_method_id(&cls, method_id, params).unwrap();
            for (i, _) in tokens.iter().enumerate() {
                let opt_offsets: Option<(usize, Offsets)> = encoding.token_to_chars(i);
                match &opt_offsets {
                    Some((_, offsets)) => unsafe {
                        let offsets_vec: Vec<jvalue> = vec![
                            JValue::Int((*offsets).0 as jint).as_jni(),
                            JValue::Int((*offsets).1 as jint).as_jni(),
                        ];
                        let obj = env
                            .new_object_unchecked(&cls, constructor, &offsets_vec[..])
                            .unwrap();
                        env.set_object_array_element(&array, i, obj).unwrap();
                    },
                    None => {}
                }
            }
            array
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getOverflowCount(
    _: EnvUnowned<'_>,
    _: JObject,
    handle: jlong,
) -> jint {
    let encoding = cast_handle::<Encoding>(handle);
    let count = encoding.get_overflowing().len();
    count as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getOverflowing<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
) -> JLongArray<'local> {
    env.with_env(|env| -> Result<JLongArray<'local>, Error> {
        Ok({
            let encoding = cast_handle::<Encoding>(handle);
            let handles = encoding
                .get_overflowing()
                .clone()
                .into_iter()
                .map(|c| to_handle(c))
                .collect::<Vec<_>>();
            let size = handles.len() as jsize;
            let ret = env.new_long_array(size as usize).unwrap();
            env.set_long_array_region(&ret, 0, &handles).unwrap();
            ret
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_decode<'local>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
    ids: JLongArray<'local>,
    skip_special_tokens: jboolean,
) -> JString<'local> {
    env.with_env(|env| -> Result<JString<'local>, Error> {
        Ok({
            let tokenizer = cast_handle::<Tokenizer>(handle);
            let long_ids =
                unsafe { env.get_array_elements(&ids, ReleaseMode::NoCopyBack) }.unwrap();
            let long_ids_ptr = long_ids.as_ptr();
            let len = long_ids.len();
            let mut decode_ids: Vec<u32> = Vec::new();
            for i in 0..len {
                unsafe {
                    let val = long_ids_ptr.add(i);
                    decode_ids.push(*val as u32);
                }
            }
            let decoding: String = tokenizer
                .decode(&*decode_ids, skip_special_tokens == JNI_TRUE)
                .unwrap();
            let ret = env
                .new_string(&decoding)
                .expect("Couldn't create java string!");

            ret
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_batchDecode<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
    batch_ids: JObjectArray<'local, JLongArray<'local>>,
    skip_special_tokens: jboolean,
) -> JObjectArray<'local> {
    env.with_env(|env| -> Result<JObjectArray<'local>, Error> {
        Ok({
            let tokenizer = cast_handle::<Tokenizer>(handle);
            let batch_len = env.get_array_length(&batch_ids).unwrap();
            let mut batch_decode_input: Vec<Vec<u32>> = Vec::new();
            unsafe {
                for i in 0..batch_len {
                    let item: JLongArray<'local> = env
                        .get_object_array_element(&batch_ids, i as usize)
                        .unwrap();
                    let sequence_ids = env
                        .get_array_elements(&item, ReleaseMode::NoCopyBack)
                        .unwrap();
                    let sequence_ids_ptr = sequence_ids.as_ptr();
                    let sequence_len = sequence_ids.len();
                    let mut decode_ids: Vec<u32> = Vec::new();
                    for i in 0..sequence_len {
                        let val = sequence_ids_ptr.add(i);
                        decode_ids.push(*val as u32);
                    }
                    batch_decode_input.push(decode_ids);
                }
            }
            let mut references: Vec<&[u32]> = Vec::new();
            for reference in batch_decode_input.iter() {
                references.push(reference);
            }
            let decoding: Vec<String> = tokenizer
                .decode_batch(&references, skip_special_tokens == JNI_TRUE)
                .unwrap();
            let ret = env
                .new_object_array(batch_len, jni_str!("java/lang/String"), JObject::null())
                .unwrap();
            for (i, decode) in decoding.iter().enumerate() {
                let item: JString = env.new_string(&decode).unwrap();
                env.set_object_array_element(&ret, i, item).unwrap();
            }
            ret
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getTruncationStrategy<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
) -> JString<'local> {
    env.with_env(|env| -> Result<JString<'local>, Error> {
        Ok({
            let tokenizer = cast_handle::<Tokenizer>(handle);
            let truncation = tokenizer.get_truncation();
            let strategy = match truncation {
                Some(val) => val.strategy.as_ref(),
                None => "DO_NOT_TRUNCATE",
            };

            let ret = env
                .new_string(strategy.to_string())
                .expect("Couldn't create java string!");

            ret
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getPaddingStrategy<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
) -> JString<'local> {
    env.with_env(|env| -> Result<JString<'local>, Error> {
        Ok({
            let tokenizer = cast_handle::<Tokenizer>(handle);
            let padding = tokenizer.get_padding();
            let strategy = match padding {
                Some(val) => match val.strategy {
                    PaddingStrategy::BatchLongest => "LONGEST",
                    _ => "MAX_LENGTH",
                },
                None => "DO_NOT_PAD",
            };

            let ret = env
                .new_string(strategy)
                .expect("Couldn't create java string!");

            ret
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getMaxLength(
    _: EnvUnowned<'_>,
    _: JObject,
    handle: jlong,
) -> jint {
    let tokenizer = cast_handle::<Tokenizer>(handle);
    let truncation = tokenizer.get_truncation();
    let mut max_length = match truncation {
        Some(val) => val.max_length as jint,
        None => -1,
    };
    if max_length == -1 {
        let padding = tokenizer.get_padding();
        max_length = match padding {
            Some(param) => match param.strategy {
                PaddingStrategy::Fixed(i) => i as jint,
                _ => -1,
            },
            _ => -1,
        };
    }
    max_length
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getStride(
    _: EnvUnowned<'_>,
    _: JObject,
    handle: jlong,
) -> jint {
    let tokenizer = cast_handle::<Tokenizer>(handle);
    let truncation = tokenizer.get_truncation();
    let ret = match truncation {
        Some(val) => val.stride,
        None => 0,
    };
    ret as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_getPadToMultipleOf(
    _: EnvUnowned<'_>,
    _: JObject,
    handle: jlong,
) -> jint {
    let tokenizer = cast_handle::<Tokenizer>(handle);
    let padding = tokenizer.get_padding();
    let ret = match padding {
        Some(val) => val.pad_to_multiple_of.unwrap_or(0),
        None => 0,
    };
    ret as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_setPadding<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
    max_length: jint,
    padding_strategy: JString,
    pad_to_multiple_of: jint,
) {
    env.with_env(|env| -> Result<(), Error> {
        Ok({
            let strategy: String = env
                .get_string(&padding_strategy)
                .expect("Couldn't get java string!")
                .into();
            let len = max_length as usize;
            let res_strategy = match strategy.as_ref() {
                "LONGEST" => Ok(PaddingStrategy::BatchLongest),
                "MAX_LENGTH" => Ok(PaddingStrategy::Fixed(len)),
                _ => Err("strategy must be one of [longest, max_length]"),
            };

            let res_pad_to_multiple_of = match pad_to_multiple_of as usize {
                0 => None,
                val => Some(val),
            };

            let tokenizer = cast_handle_mut::<Tokenizer>(handle);

            if let Some(padding_params) = tokenizer.get_padding_mut() {
                padding_params.strategy = res_strategy.unwrap();
                padding_params.pad_to_multiple_of = res_pad_to_multiple_of;
            } else {
                let padding_params = PaddingParams {
                    strategy: res_strategy.unwrap(),
                    pad_to_multiple_of: res_pad_to_multiple_of,
                    ..Default::default()
                };
                tokenizer.with_padding(Some(padding_params));
            }
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_setPaddingWithTokenAndId<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
    max_length: jint,
    padding_strategy: JString,
    padding_token: JString,
    pad_id: jint,
    pad_to_multiple_of: jint,
) {
    env.with_env(|env| -> Result<(), Error> {
        Ok({
            let strategy: String = env
                .get_string(&padding_strategy)
                .expect("Couldn't get java string!")
                .into();

            let pad_token: String = env
                .get_string(&padding_token)
                .expect("Couldn't get java string!")
                .into();
            let len = max_length as usize;
            let id = pad_id as u32;
            let res_strategy = match strategy.as_ref() {
                "LONGEST" => Ok(PaddingStrategy::BatchLongest),
                "MAX_LENGTH" => Ok(PaddingStrategy::Fixed(len)),
                _ => Err("strategy must be one of [longest, max_length]"),
            };

            let res_pad_to_multiple_of = match pad_to_multiple_of as usize {
                0 => None,
                val => Some(val),
            };

            let tokenizer = cast_handle_mut::<Tokenizer>(handle);

            if let Some(padding_params) = tokenizer.get_padding_mut() {
                padding_params.strategy = res_strategy.unwrap();
                padding_params.pad_to_multiple_of = res_pad_to_multiple_of;
                padding_params.pad_token = pad_token;
                padding_params.pad_id = id;
            } else {
                let padding_params = PaddingParams {
                    strategy: res_strategy.unwrap(),
                    pad_to_multiple_of: res_pad_to_multiple_of,
                    pad_token: pad_token,
                    pad_id: id,
                    ..Default::default()
                };
                tokenizer.with_padding(Some(padding_params));
            }
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_disablePadding(
    _: EnvUnowned<'_>,
    _: JObject,
    handle: jlong,
) {
    let tokenizer = cast_handle_mut::<Tokenizer>(handle);
    tokenizer.with_padding(None);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_setTruncation<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _: JObject,
    handle: jlong,
    truncation_max_length: jint,
    truncation_strategy: JString,
    truncation_stride: jint,
) {
    env.with_env(|env| -> Result<(), Error> {
        Ok({
            let strategy: String = env
                .get_string(&truncation_strategy)
                .expect("Couldn't get java string!")
                .into();
            let res_strategy = match strategy.as_ref() {
                "LONGEST_FIRST" => Ok(TruncationStrategy::LongestFirst),
                "ONLY_FIRST" => Ok(TruncationStrategy::OnlyFirst),
                "ONLY_SECOND" => Ok(TruncationStrategy::OnlySecond),
                _ => Err("strategy must be one of [longest_first, only_first, only_second]"),
            };

            let tokenizer = cast_handle_mut::<Tokenizer>(handle);

            if let Some(truncation_params) = tokenizer.get_truncation_mut() {
                truncation_params.strategy = res_strategy.unwrap();
                truncation_params.stride = truncation_stride as usize;
                truncation_params.max_length = truncation_max_length as usize;
            } else {
                let truncation_params = TruncationParams {
                    strategy: res_strategy.unwrap(),
                    stride: truncation_stride as usize,
                    max_length: truncation_max_length as usize,
                    ..Default::default()
                };
                let _ = tokenizer.with_truncation(Some(truncation_params));
            }
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ai_djl_huggingface_tokenizers_jni_TokenizersLibrary_disableTruncation(
    _: EnvUnowned<'_>,
    _: JObject,
    handle: jlong,
) {
    let tokenizer = cast_handle_mut::<Tokenizer>(handle);
    let _ = tokenizer.with_truncation(None);
}

fn to_handle<T: 'static>(val: T) -> jlong {
    let handle = Box::into_raw(Box::new(val)) as jlong;
    handle
}

/// A shared view of a handle's value. Every entry point that only reads uses this one, so threads sharing a tokenizer
/// never hold two exclusive references to it.
fn cast_handle<T>(handle: jlong) -> &'static T {
    assert_ne!(handle, 0, "Invalid handle value");

    let ptr = handle as *const T;
    unsafe { &*ptr }
}

/// An exclusive view, for the padding and truncation setters only. The caller configures a tokenizer before sharing it.
fn cast_handle_mut<T>(handle: jlong) -> &'static mut T {
    assert_ne!(handle, 0, "Invalid handle value");

    let ptr = handle as *mut T;
    unsafe { &mut *ptr }
}

fn drop_handle<T: 'static>(handle: jlong) {
    unsafe {
        let _ = Box::from_raw(handle as *mut T);
    }
}

fn to_string_array(env: &mut Env<'_>, data: Vec<String>) -> Result<jobjectArray, Error> {
    let arr = env.new_object_array(
        data.len() as i32,
        jni_str!("java/lang/String"),
        JObject::null(),
    )?;

    for (i, val) in data.into_iter().enumerate() {
        let s = env.new_string(val)?;
        env.set_object_array_element(&arr, i, s)?;
    }

    Ok(arr.into_raw())
}
