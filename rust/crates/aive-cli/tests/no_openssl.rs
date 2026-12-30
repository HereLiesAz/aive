//! OpenSSL stays out of the build: TLS here is rustls. Android and Windows cross builds have no OpenSSL to link, and a
//! second TLS stack is a second set of certificates and advisories to follow. The lock file is what is built, so it is what
//! is read: a feature switched on in some dependency shows up here first.

use std::path::Path;

/// `openssl-probe` is not on the list: it only looks for the system's certificate files and links nothing.
const FORBIDDEN: [&str; 6] = [
    "openssl",
    "openssl-sys",
    "openssl-src",
    "native-tls",
    "tokio-native-tls",
    "hyper-tls",
];

fn packages(lock: &str) -> Vec<&str> {
    let mut names = Vec::new();
    let mut lines = lock.lines();
    while let Some(line) = lines.next() {
        if line.trim() == "[[package]]" {
            let name = lines
                .next()
                .and_then(|next| next.trim().strip_prefix("name = \""))
                .and_then(|rest| rest.strip_suffix('"'));
            names.push(name.expect("a package entry starts with its name"));
        }
    }
    names
}

#[test]
fn the_lock_file_holds_no_openssl() {
    let path = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../Cargo.lock");
    let lock = std::fs::read_to_string(&path).expect("rust/Cargo.lock is readable");
    let names = packages(&lock);

    assert!(
        names.contains(&"aive-cli"),
        "this is not the workspace's lock file"
    );
    let found: Vec<_> = names
        .into_iter()
        .filter(|name| FORBIDDEN.contains(name))
        .collect();
    assert!(
        found.is_empty(),
        "OpenSSL came back into the build through {found:?}; run `cargo tree -i <name>` and turn the feature off"
    );
}
