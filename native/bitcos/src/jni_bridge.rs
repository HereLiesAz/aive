use crate::{best_decode_backend, decode_payload, BITCOS_VERSION};
use jni::errors::{Error, LogErrorAndDefault};
use jni::objects::{JByteArray, JClass};
use jni::sys::{jbyteArray, jint, jlong};
use jni::{Env, EnvUnowned};

#[no_mangle]
pub extern "system" fn Java_com_hereliesaz_geministrator_inference_BitcosNativeBridge_abiVersion(
    _env: EnvUnowned<'_>,
    _class: JClass<'_>,
) -> jint {
    BITCOS_VERSION as jint
}

#[no_mangle]
pub extern "system" fn Java_com_hereliesaz_geministrator_inference_BitcosNativeBridge_bestDecodeBackend(
    _env: EnvUnowned<'_>,
    _class: JClass<'_>,
) -> jint {
    best_decode_backend() as jint
}

#[no_mangle]
pub extern "system" fn Java_com_hereliesaz_geministrator_inference_BitcosNativeBridge_decodePayload<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    element_count: jlong,
    presence: JByteArray<'local>,
    signs: JByteArray<'local>,
) -> jbyteArray {
    // Any failure hands Java a null array; no raw pointer is made or touched on this side.
    env.with_env(|env| -> Result<jbyteArray, Error> {
        Ok(decode_to_java(env, element_count, &presence, &signs)
            .unwrap_or_default()
            .into_raw())
    })
    .resolve::<LogErrorAndDefault>()
}

fn decode_to_java<'local>(
    env: &mut Env<'local>,
    element_count: jlong,
    presence: &JByteArray<'local>,
    signs: &JByteArray<'local>,
) -> Option<JByteArray<'local>> {
    let element_count = u64::try_from(element_count).ok()?;
    let presence = env.convert_byte_array(presence).ok()?;
    let signs = env.convert_byte_array(signs).ok()?;
    let decoded = decode_payload(element_count, &presence, &signs).ok()?;
    let bytes: Vec<u8> = decoded.iter().map(|&value| value as u8).collect();
    env.byte_array_from_slice(&bytes).ok()
}
