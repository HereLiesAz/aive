# computeRelay: end-to-end encrypted leases

Every lease, progress report and result that [distributed compute](DISTRIBUTED_COMPUTE.md) sends through `computeRelay` is sealed end to end between devices the user paired. No run between two real devices is recorded yet.

The owner's rulings: only chosen devices; Android 31 and up; progress shown in place (2026-12-15); the relay must not be able to read task contents (2026-12-25).

The `relay/` Cloudflare Worker is the remote-access relay, a different thing.

## Keys

Each node has two key pairs, private halves never leaving the device:

- **Signing**, ES256 (ECDSA P-256): enrols the node and signs every session and every sealed payload.
- **Agreement**, ECDH P-256: payloads are sealed to it. Android Keystore from API 31 (below that the device takes no part), desktop OS credential store.

Both public halves are enrolled with the pool token and an invite (below), in one request signed by the signing key. Nothing is derived from the pool token: the relay knows that token.

## Joining a pool

The pool token is the same on every device, so it alone lets nobody in. A new device needs it **and** one of:

- an **invite code** made on a device already in the pool (Settings > Other devices, **Invite a new device**). The device makes 80 random bits, shown as four groups of four characters, and sends the relay only `SHA-256("aive-compute-invite\n<pool>\n<code>")`. The person types the code on the new device. It lets one device in, once, within 15 minutes; a pool has at most 16 open. The relay keeps the hashes in memory, so its restart ends them;
- the **owner token** (`AIVE_RELAY_OWNER_TOKEN`). The relay does not start without one, and it must differ from the pool token. The first device of a pool can only join with it, because there is no device yet to invite it. It is also what lets a revoked device back.

A device already enrolled needs neither to enrol the same key again. The new device shows the relay the code itself, so a hostile relay could let another device in; that device is still unpaired, and gets and gives nothing.

## Pairing

The relay hands out public keys, so a hostile relay could hand out its own. Each device therefore keeps, for every device the user paired it with, the **pairing code** of that device's keys: the first 80 bits of `SHA-256("aive-pairing-v1\n<signing key>\n<agreement key>")`, shown as five groups of four hex digits. A device computes its own code from its own keys; the user compares it with what the other device shows for it, on both devices. A key is sealed to, or used to check a signature, only when its code is the stored one (`RelayDistributedComputeClient.pairedNode`). A changed key reads as unpaired.

## Sealing (`SealedLease.kt`, `JcaSealedLeaseCrypto`)

For one payload: a random 256-bit content key encrypts it with AES-256-GCM; for each recipient a fresh ephemeral ECDH, HKDF-SHA-256 and AES-256-GCM wrap the content key; the sender signs subject, sender, ciphertext and wrapped keys. The subject (the lease ID, or `<lease>#progress` / `<lease>#result`) is bound into both ciphers and the signature, and the receiver requires the one it expects, so a payload cannot be moved to another lease or passed off as a result.

- A slice of a split task is an ordinary lease; its number and count are inside the seal. The relay can see that leases with a common ID prefix and `:slice<i>` suffix belong together.
- A lease is sealed to every paired, enrolled, unrevoked device. What the worker reads must agree with the routing the relay used (lease ID and origin).
- Progress and results are sealed to the origin alone. A device that cannot seal to the origin sends neither; there is no plaintext fallback.
- A restarted origin takes the relay's word for which lease IDs exist (`lease_accepted`), not for what came of them: a result must still be sealed and signed by a paired device for that lease ID. It reads only the IDs its own saved runs name.

## Approvals

A run inside a lease says that its approval step completed, but only on its sender's word, so a worker never counts that. A change to a repository runs on another device only with a **signed approval** (`SignedApproval.kt`) that the worker checks itself:

1. When a person approves a step, their device signs a statement with its signing key: the run, the approval step, the device, the time, a hash of the whole workflow, the repository, and a hash of the output of every step so far. It keeps the last 200.
2. A lease for a repository change carries the statements of its run. It must name exactly one device; a change is never split or offered to several.
3. The worker requires that the sender is paired, that the signature is by the sender's paired key, that the approval step comes before the change in the workflow and is not conditional, and that the workflow, the repository and the carried output still have the hashes that were signed. Anything else is refused, with the reason.
4. The worker's usual checks still apply: the repository must be linked to a project on the worker's own device.
5. The worker writes the lease down as done **before** it starts, so a change is never made twice. If the worker stops half-way, the lease is not run again and stays open until the relay's 24-hour limit cancels it.

What this proves is that the paired device recorded an approval of exactly this work. It cannot prove that a person's finger was on the button: a paired device that is itself taken over can sign. An approval given before this device joined the pool is not signed, and a workflow amended after the approval needs a new one; the step then has to run on its own device. Steps that dispatch GitHub Actions are still never run for another device, approved or not.

## What the relay still sees

Node IDs, display names, public keys and node descriptors; which node published and claimed which lease; the routing: a hashed lease ID, origin, requirements (capabilities, accelerators, CPU and memory floors, model IDs, required or preferred node IDs), the executor kind, times and lease duration; the final status (completed or failed); and sizes. It does not see the project, workflow, run, task, role, executor contents, artifacts or messages.

It can still drop, delay or withhold messages, forge a cancellation or requeue, and offer a sealed lease again. A device that ran a lease and sent its result records the lease ID and never runs it again, and an offer whose sealed timestamp is over 25 hours old is ignored. A lease cut off before its result was sent can still be run again (a repository change cannot, see Approvals), and so can one offered to a second paired device that never saw it.

## Revocation

A revoked device is left out of everything sealed afterwards. It may have read what it already held.

## Not in this design

Forward secrecy for stored payloads, and hiding traffic patterns from the relay.
