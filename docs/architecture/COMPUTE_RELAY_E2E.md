# computeRelay: end-to-end encrypted leases

Status: **built, not yet run** (owner's answers 2026-12-15: only allowed nodes; Android 31 and up; progress shown in place, one updating status, not a log; build before 1.0). Built: the sealing crypto (`SealedLease.kt`, `JcaSealedLeaseCrypto`), the protocol (`DistributedLeaseRouting`, sealed publish, progress, result and offer messages, the enrolled encryption key), the relay (`computeRelay`, the Ktor server: routes by `routing`, offers a sealed lease only to the nodes it was sealed for, counts outcomes from the clear status), the client (`LeaseSealing`: seals on publish, opens on offer, seals progress and results to the origin alone), the desktop and Android keys (the Keystore from API 31; below it a device takes no part), and the Settings switch per node. Lease progress is one state per lease, replaced in place. Not verified: the whole path has never been compiled or run, and how the task log treats each progress update. The `relay/` Cloudflare Worker is the remote-access relay for IDEaz, a different thing, and is untouched.

## What is true today

- A node has one key pair, ES256 (ECDSA P-256), in the Android Keystore or the desktop OS store (`ComputeNodeSigner`). It enrols its public key once with the pool token (`/v1/compute/{poolId}/enrol`), and every session is signed with it (`NodeSignatures`).
- Revoking another node needs the pool owner's token (`RelayPool.revoke`).
- A lease (`DistributedTaskEnvelope`: project, workflow definition, run, task, role, executor) is published to the relay as plain JSON (`PublishLease`) and offered to workers (`LeaseOffered`). Results come back plain (`CompleteLease`). So the relay, and anyone who runs it, can read every task and result. TLS protects the wire only.

## Goal

The relay routes leases without being able to read them. A node can read a lease only if the origin chose that node. A relay that is hostile or breached sees who talks to whom, when, and how much, and nothing of the work.

## Design

**Keys.** Each node gets a second key pair, ECDH P-256, beside its signing key, and enrols its public half in the same enrolment request (a new field; signed by the existing signing key, so the relay and the other nodes know it belongs to the node). The pool's node list (`EnrolledNodes`) carries it.

**Sealing a lease.** The origin picks the recipients: the nodes the keeper has allowed to take work (a list in Settings; not simply every enrolled node). For one lease it:
1. makes a random 256-bit content key and encrypts the envelope JSON once with AES-256-GCM (the lease id and origin id as associated data, so a ciphertext cannot be moved to another lease);
2. for each recipient, does ECDH with a fresh ephemeral key against the recipient's public key, derives a wrapping key with HKDF-SHA-256, and wraps the content key with AES-256-GCM;
3. signs the whole sealed lease (ciphertext, wrapped keys, ids) with its signing key.

The relay stores and forwards that. What stays in the clear, because routing needs it: lease id, origin node id, the minimum requirements a worker is matched on (capability class, memory tier), size, and times. The task, project, run, role and executor go inside.

**Opening.** A worker checks the origin's signature, finds its own wrapped key, unwraps, decrypts, and runs it.

**Results.** Sealed the same way to the origin alone (the worker has the origin's public key from the node list). Progress messages carry only a status and a percentage in the clear, or are sealed too (an open choice below).

**Revocation.** Revoking a node removes it from the recipient list of every lease sealed after that. It does not unseal anything already delivered: a revoked node may have read leases it already held. Say so in the Settings text.

**What the relay still sees.** Node ids and names, who published and who claimed which lease, timing, sizes and the routing requirements. Say so too.

## What it takes

- Common code has no AES-GCM, HKDF or ECDH. Needed: an `expect`/`actual` crypto seam with JCA on desktop and Android (BouncyCastle is not required: `KeyAgreement("ECDH")`, `Cipher("AES/GCM/NoPadding")` and an HKDF written over HMAC are in the platform).
- **Android's ECDH key.** The Keystore can do ECDH only from API 31 (`PURPOSE_AGREE_KEY`); this app supports 26. Below 31 the key would have to be an ordinary key kept encrypted under a Keystore AES key, which is weaker. Choice for the owner below.
- Protocol version bump (`DISTRIBUTED_COMPUTE_PROTOCOL_VERSION`), with the relay refusing plain leases from a version that seals, and old nodes told to update.
- The Cloudflare Worker relay (`relay/`) forwards sealed leases untouched; it needs no key.
- Tests: seal/open round trip, a lease moved to another id fails, a wrong recipient cannot open, a revoked node is not in the next seal, the relay's stored form contains no plaintext field.

## Open questions for the owner

1. **Recipients**: only nodes the keeper allows (recommended), or every enrolled node?
2. **Android 26 to 30**: refuse distributed compute there, or accept the weaker key store?
3. **Progress**: plain status and percentage (simpler, leaks that a task is at 40%), or sealed?
4. **Scope**: do this before 1.0 or keep computeRelay out of 1.0 (the Play build already hides it)?

## Not in this design

Forward secrecy for stored results, hiding the traffic pattern from the relay, and a second factor on enrolment. All possible later; none is needed for "the relay cannot read the work".
