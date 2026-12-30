# computeRelay: end-to-end encrypted leases

Every lease, progress report and result that [distributed compute](DISTRIBUTED_COMPUTE.md) sends through `computeRelay` is sealed end to end between devices the user paired. No run between two real devices is recorded yet.

The owner's rulings: only chosen devices; Android 31 and up; progress shown in place (2026-12-15); the relay must not be able to read task contents (2026-12-25).

The `relay/` Cloudflare Worker is the remote-access relay, a different thing.

## Keys

Each node has two key pairs, private halves never leaving the device:

- **Signing**, ES256 (ECDSA P-256): enrols the node and signs every session and every sealed payload.
- **Agreement**, ECDH P-256: payloads are sealed to it. Android Keystore from API 31 (below that the device takes no part), desktop OS credential store.

Both public halves are enrolled with the pool token, in one request signed by the signing key. Nothing is derived from the pool token: the relay knows that token.

## Pairing

The relay hands out public keys, so a hostile relay could hand out its own. Each device therefore keeps, for every device the user paired it with, the **pairing code** of that device's keys: the first 80 bits of `SHA-256("aive-pairing-v1\n<signing key>\n<agreement key>")`, shown as five groups of four hex digits. A device computes its own code from its own keys; the user compares it with what the other device shows for it, on both devices. A key is sealed to, or used to check a signature, only when its code is the stored one (`RelayDistributedComputeClient.pairedNode`). A changed key reads as unpaired.

## Sealing (`SealedLease.kt`, `JcaSealedLeaseCrypto`)

For one payload: a random 256-bit content key encrypts it with AES-256-GCM; for each recipient a fresh ephemeral ECDH, HKDF-SHA-256 and AES-256-GCM wrap the content key; the sender signs subject, sender, ciphertext and wrapped keys. The subject (the lease ID, or `<lease>#progress` / `<lease>#result`) is bound into both ciphers and the signature, and the receiver requires the one it expects, so a payload cannot be moved to another lease or passed off as a result.

- A slice of a split task is an ordinary lease; its number and count are inside the seal. The relay can see that leases with a common ID prefix and `:slice<i>` suffix belong together.
- A lease is sealed to every paired, enrolled, unrevoked device. What the worker reads must agree with the routing the relay used (lease ID and origin).
- Progress and results are sealed to the origin alone. A device that cannot seal to the origin sends neither; there is no plaintext fallback.
- A restarted origin takes the relay's word for which lease IDs exist (`lease_accepted`), not for what came of them: a result must still be sealed and signed by a paired device for that lease ID. It reads only the IDs its own saved runs name.

## What the relay still sees

Node IDs, display names, public keys and node descriptors; which node published and claimed which lease; the routing: a hashed lease ID, origin, requirements (capabilities, accelerators, CPU and memory floors, model IDs, required or preferred node IDs), the executor kind, times and lease duration; the final status (completed or failed); and sizes. It does not see the project, workflow, run, task, role, executor contents, artifacts or messages.

It can still drop, delay or withhold messages, forge a cancellation or requeue, and offer a sealed lease again. A device that ran a lease and sent its result records the lease ID and never runs it again, and an offer whose sealed timestamp is over 25 hours old is ignored. A lease cut off before its result was sent can still be run again, and so can one offered to a second paired device that never saw it.

## Revocation

A revoked device is left out of everything sealed afterwards. It may have read what it already held.

## Not in this design

Forward secrecy for stored payloads, hiding traffic patterns from the relay, and a second factor on enrolment.
