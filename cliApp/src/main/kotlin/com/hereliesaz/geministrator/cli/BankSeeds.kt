package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.DesktopDistributedComputeCredentialStore
import com.hereliesaz.geministrator.StoredSecret
import com.hereliesaz.geministrator.memory.MemoryBankSeed
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/** Where the one seed of the encrypted memory banks is kept on this device. */
interface BankSeeds {
    /** The seed in use, or null when there is none yet. Refuses (rather than answering null) when the store cannot be read. */
    fun current(): MemoryBankSeed?

    /** The seed in use before another was brought in, or null. */
    fun previous(): MemoryBankSeed?

    /** The seed in use, made and kept now when there is none: one seed also when two sessions begin at once. */
    fun currentOrNew(): MemoryBankSeed

    /** Keeps [seed] as the one in use, and the one it replaces as [previous]. Refuses when it cannot be kept for good. */
    fun keep(seed: MemoryBankSeed)
}

/**
 * The operating system's credential store, as the app's other secrets ([DesktopDistributedComputeCredentialStore]). `AIVE_BANK_SEED` comes
 * first where it is set: that is how the workflow (and a machine with no credential store) gets the seed. It is never written anywhere.
 */
class DeviceBankSeeds(
    private val environment: Map<String, String> = System.getenv(),
    private val lockFolder: File = File(System.getProperty("user.home"), ".aive"),
) : BankSeeds {
    override fun currentOrNew(): MemoryBankSeed = current() ?: run {
        lockFolder.mkdirs()
        FileChannel.open(File(lockFolder, "memory-seed.lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use { current() ?: MemoryBankSeed.generate().also(::keep) }
        }
    }

    override fun current(): MemoryBankSeed? {
        environment[VARIABLE]?.takeIf(String::isNotBlank)?.let {
            return MemoryBankSeed.parse(it) ?: throw MemoryRefused("$VARIABLE is set but is not a memory seed.")
        }
        return read(DesktopDistributedComputeCredentialStore.forMemoryBanks())
    }

    override fun previous(): MemoryBankSeed? =
        if (environment[VARIABLE].isNullOrBlank()) read(DesktopDistributedComputeCredentialStore.forMemoryBanks(previous = true)) else null

    private fun read(store: DesktopDistributedComputeCredentialStore): MemoryBankSeed? = when (val stored = store.readSecret()) {
        is StoredSecret.Found -> MemoryBankSeed.parse(stored.value) ?: throw MemoryRefused("The memory seed in the credential store is damaged.")
        StoredSecret.Absent -> null
        StoredSecret.Unreadable -> throw MemoryRefused("The credential store did not answer. Unlock it and try again.")
    }

    override fun keep(seed: MemoryBankSeed) {
        if (!environment[VARIABLE].isNullOrBlank()) throw MemoryRefused("$VARIABLE is set, so the seed comes from there and none is stored.")
        val old = current()
        if (old == seed) return
        if (old != null) write(DesktopDistributedComputeCredentialStore.forMemoryBanks(previous = true), old)
        write(DesktopDistributedComputeCredentialStore.forMemoryBanks(), seed)
    }

    private fun write(store: DesktopDistributedComputeCredentialStore, seed: MemoryBankSeed) {
        store.writeToken(seed.secretText())
        // A seed held for this process only would leave banks nobody can open.
        if (store.notice != null) {
            throw MemoryRefused(
                "This computer has no credential store to keep the memory seed in (macOS Keychain, Windows, or Linux with secret-tool), " +
                    "so no memory was saved. On a machine without one, set $VARIABLE in its environment.",
            )
        }
    }

    companion object {
        /** The environment variable, and the name of the repository secret. */
        const val VARIABLE = "AIVE_BANK_SEED"
    }
}
