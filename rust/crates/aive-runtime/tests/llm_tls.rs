//! A real TLS 1.3 handshake: the client (rustls + graviola) talks to a local
//! rustls server (also graviola) with a self-signed certificate generated here,
//! in the test only. Nothing leaves 127.0.0.1.

use aive_runtime::llm::{
    build_client, build_client_with_roots, stream_chat, ChatRequest, StreamLimits,
};
use rcgen::{CertificateParams, KeyPair, SanType};
use std::net::{IpAddr, Ipv4Addr};
use std::sync::Arc;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::sync::mpsc;
use tokio_rustls::rustls::pki_types::{CertificateDer, PrivateKeyDer, PrivatePkcs8KeyDer};
use tokio_rustls::rustls::ServerConfig;
use tokio_rustls::TlsAcceptor;

struct TlsFake {
    url: String,
    cert_der: Vec<u8>,
    handshakes: Arc<std::sync::atomic::AtomicUsize>,
}

const BODY: &str = "data: {\"choices\":[{\"delta\":{\"content\":\"secure hello\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n";

async fn serve_tls() -> TlsFake {
    let key = KeyPair::generate().unwrap();
    let mut params = CertificateParams::new(Vec::<String>::new()).unwrap();
    params.subject_alt_names = vec![SanType::IpAddress(IpAddr::V4(Ipv4Addr::LOCALHOST))];
    let cert = params.self_signed(&key).unwrap();
    let cert_der = cert.der().to_vec();
    let provider = Arc::new(rustls_graviola::default_provider());
    let config = ServerConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()
        .unwrap()
        .with_no_client_auth()
        .with_single_cert(
            vec![CertificateDer::from(cert_der.clone())],
            PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(key.serialize_der())),
        )
        .unwrap();
    let acceptor = TlsAcceptor::from(Arc::new(config));
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!(
        "https://127.0.0.1:{}/v1/chat/completions",
        listener.local_addr().unwrap().port()
    );
    let handshakes = Arc::new(std::sync::atomic::AtomicUsize::new(0));
    let h = handshakes.clone();
    tokio::spawn(async move {
        loop {
            let Ok((sock, _)) = listener.accept().await else {
                return;
            };
            let (acceptor, h) = (acceptor.clone(), h.clone());
            tokio::spawn(async move {
                let Ok(mut tls) = acceptor.accept(sock).await else {
                    return;
                };
                h.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
                let mut seen = Vec::new();
                let mut buf = [0u8; 4096];
                while !seen.windows(4).any(|w| w == b"\r\n\r\n") {
                    match tls.read(&mut buf).await {
                        Ok(0) | Err(_) => return,
                        Ok(n) => seen.extend_from_slice(&buf[..n]),
                    }
                }
                tokio::time::sleep(std::time::Duration::from_millis(20)).await;
                let head = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    BODY.len()
                );
                let _ = tls.write_all(head.as_bytes()).await;
                let _ = tls.write_all(BODY.as_bytes()).await;
                let _ = tls.shutdown().await;
            });
        }
    });
    TlsFake {
        url,
        cert_der,
        handshakes,
    }
}

fn request(url: &str) -> ChatRequest {
    ChatRequest {
        url: url.into(),
        api_key: Some("k".into()),
        headers: vec![],
        body: serde_json::json!({"model":"m","messages":[{"role":"user","content":"hi"}],"stream":true}),
    }
}

#[tokio::test]
async fn a_tls13_stream_over_a_trusted_self_signed_certificate_works() {
    let fake = serve_tls().await;
    let client = build_client_with_roots(std::slice::from_ref(&fake.cert_der)).unwrap();
    let (tx, mut rx) = mpsc::channel(8);
    let result = stream_chat(&client, &request(&fake.url), &StreamLimits::default(), &tx)
        .await
        .unwrap();
    assert_eq!(result.text, "secure hello");
    assert!(rx.recv().await.is_some());
    assert_eq!(
        fake.handshakes.load(std::sync::atomic::Ordering::SeqCst),
        1,
        "one completed handshake"
    );
}

#[tokio::test]
async fn an_untrusted_certificate_is_refused_and_no_request_is_sent() {
    let fake = serve_tls().await;
    // The default client trusts only the bundled public roots, not this certificate.
    let client = build_client().unwrap();
    let (tx, _rx) = mpsc::channel(8);
    let err = stream_chat(&client, &request(&fake.url), &StreamLimits::default(), &tx)
        .await
        .unwrap_err();
    assert_eq!(
        err.status, None,
        "the failure is before any HTTP response: {}",
        err.message
    );
    assert_eq!(
        fake.handshakes.load(std::sync::atomic::Ordering::SeqCst),
        0,
        "the handshake must not complete"
    );
}

#[tokio::test]
async fn a_different_trusted_certificate_does_not_vouch_for_this_server() {
    let fake = serve_tls().await;
    let other = serve_tls().await;
    let client = build_client_with_roots(std::slice::from_ref(&other.cert_der)).unwrap();
    let (tx, _rx) = mpsc::channel(8);
    assert!(
        stream_chat(&client, &request(&fake.url), &StreamLimits::default(), &tx)
            .await
            .is_err()
    );
}
