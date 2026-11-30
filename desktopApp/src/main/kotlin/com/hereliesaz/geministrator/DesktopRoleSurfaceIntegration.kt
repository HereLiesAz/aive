package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleSurface
import com.hereliesaz.geministrator.domain.SpreadsheetFormat
import com.hereliesaz.geministrator.domain.SpreadsheetSource
import com.hereliesaz.geministrator.domain.SqlDatabaseSource
import com.hereliesaz.geministrator.net.boundedBodyText
import com.hereliesaz.geministrator.net.boundedBytes
import com.hereliesaz.geministrator.workflow.AiveRoleSurfaceEnvelope
import com.hereliesaz.geministrator.workflow.AiveSurfaceMutation
import com.hereliesaz.geministrator.workflow.AiveSurfaceMutationOperation
import com.hereliesaz.geministrator.workflow.AiveSurfaceTable
import com.hereliesaz.geministrator.workflow.DelimitedTableCodec
import com.hereliesaz.geministrator.workflow.RoleSurfaceIntegration
import com.hereliesaz.geministrator.workflow.XlsxCodec
import com.hereliesaz.geministrator.workflow.writableSurface
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The desktop's spreadsheet and SQLite role surfaces: the same contract as the Android integration
 * (`AndroidRoleSurfaceIntegration`), over `java.io.File` and JDBC instead of the Android file, content-resolver and
 * `SQLiteDatabase` APIs. The XLSX reader and writer is the shared [XlsxCodec].
 *
 * App-owned files live under [root] (`~/.aive/role-surfaces`): spreadsheets in `spreadsheets/`, SQLite databases in
 * `databases/`, and one empty marker file per applied mutation key in `mutations/`, so a mutation that was applied
 * once is not applied again when the workflow runtime replays the step. A document URI on the desktop is a `file:`
 * URI or a plain path (what the file picker returns); any other scheme is refused.
 */
internal class DesktopRoleSurfaceIntegration(
    private val httpClient: HttpClient,
    private val root: File = defaultRoot(),
) : RoleSurfaceIntegration {
    private val spreadsheetRoot = File(root, "spreadsheets")
    private val databaseRoot = File(root, "databases")
    private val mutationRoot = File(root, "mutations")
    private val mutationMutex = Mutex()

    override fun supports(surface: RoleSurface): Boolean =
        surface is RoleSurface.Spreadsheet || surface is RoleSurface.Sql

    override suspend fun resolve(surface: RoleSurface): AiveRoleSurfaceEnvelope = when (surface) {
        is RoleSurface.Spreadsheet -> resolveSpreadsheet(surface)
        is RoleSurface.Sql -> resolveSql(surface)
        is RoleSurface.Flowchart -> error("Flowcharts are resolved by the common role-surface runtime")
    }

    override suspend fun apply(
        surface: RoleSurface,
        mutation: AiveSurfaceMutation,
        mutationKey: String,
    ) = mutationMutex.withLock {
        require(surface.writableSurface()) { "Surface ${surface.alias} is read-only" }
        val marker = mutationMarker(mutationKey)
        if (marker.exists()) return@withLock
        when (surface) {
            is RoleSurface.Spreadsheet -> applySpreadsheet(surface, mutation)
            is RoleSurface.Sql -> applySql(surface, mutation)
            is RoleSurface.Flowchart -> error("Flowchart surfaces are read-only")
        }
        try {
            withContext(Dispatchers.IO) { writeMarker(marker) }
        } catch (failure: java.io.IOException) {
            throw IllegalStateException("Surface mutation was applied but replay marker could not be persisted", failure)
        }
    }

    private suspend fun resolveSpreadsheet(
        surface: RoleSurface.Spreadsheet,
    ): AiveRoleSurfaceEnvelope = withContext(Dispatchers.IO) {
        val format = resolveSpreadsheetFormat(surface)
        val table = if (format == SpreadsheetFormat.Xlsx) {
            XlsxCodec.parse(
                bytes = readSpreadsheetBytes(surface),
                firstRowHeaders = surface.firstRowHeaders,
                maxRows = surface.maxRows,
            )
        } else {
            val text = readSpreadsheetText(surface)
            require(text.encodeToByteArray().size <= MAX_SPREADSHEET_BYTES) {
                "Spreadsheet surface ${surface.alias} exceeds ${MAX_SPREADSHEET_BYTES / 1024 / 1024} MiB"
            }
            DelimitedTableCodec.parse(
                text = text,
                delimiter = if (format == SpreadsheetFormat.Tsv) '\t' else ',',
                firstRowHeaders = surface.firstRowHeaders,
                maxRows = surface.maxRows,
            )
        }
        AiveRoleSurfaceEnvelope(
            alias = surface.alias,
            kind = "spreadsheet",
            writable = surface.writableSurface(),
            table = table,
            metadata = mapOf(
                "format" to format.name.lowercase(),
                "source" to surface.source.surfaceSourceLabel(),
            ),
        )
    }

    private suspend fun resolveSql(
        surface: RoleSurface.Sql,
    ): AiveRoleSurfaceEnvelope = withContext(Dispatchers.IO) {
        val opened = openSqlite(surface.source, writable = false)
        try {
            opened.connection.createStatement().use { statement ->
                statement.executeQuery(surface.query).use { results ->
                    val meta = results.metaData
                    val columns = (1..meta.columnCount).map { meta.getColumnLabel(it) }
                    val rows = mutableListOf<Map<String, String?>>()
                    var truncated = false
                    while (results.next()) {
                        if (rows.size >= surface.maxRows) {
                            truncated = true
                            break
                        }
                        rows += columns.mapIndexed { index, name ->
                            name to results.cellAsString(index + 1)
                        }.toMap(linkedMapOf())
                    }
                    AiveRoleSurfaceEnvelope(
                        alias = surface.alias,
                        kind = "sql",
                        writable = surface.writableSurface(),
                        table = AiveSurfaceTable(
                            columns = columns,
                            rows = rows,
                            truncated = truncated,
                        ),
                        metadata = mapOf(
                            "dialect" to surface.dialect.name.lowercase(),
                            "source" to surface.source.surfaceSourceLabel(),
                            "query" to surface.query,
                        ),
                    )
                }
            }
        } finally {
            runCatching { opened.connection.close() }
            opened.temporaryCopy?.delete()
        }
    }

    private suspend fun applySpreadsheet(
        surface: RoleSurface.Spreadsheet,
        mutation: AiveSurfaceMutation,
    ) = withContext(Dispatchers.IO) {
        require(mutation.operation in setOf(
            AiveSurfaceMutationOperation.AppendRows,
            AiveSurfaceMutationOperation.ReplaceRows,
        )) {
            "Spreadsheet surface ${surface.alias} only accepts AppendRows or ReplaceRows mutations"
        }
        require(mutation.rows.size <= MAX_MUTATION_ROWS) {
            "Spreadsheet mutation exceeds $MAX_MUTATION_ROWS rows"
        }

        val format = resolveSpreadsheetFormat(surface)
        val delimiter = if (format == SpreadsheetFormat.Tsv) '\t' else ','
        val existing = if (mutation.operation == AiveSurfaceMutationOperation.AppendRows) {
            if (format == SpreadsheetFormat.Xlsx) {
                XlsxCodec.parse(
                    bytes = readSpreadsheetBytes(surface),
                    firstRowHeaders = surface.firstRowHeaders,
                    maxRows = MAX_STORED_ROWS,
                )
            } else {
                DelimitedTableCodec.parse(
                    text = readSpreadsheetText(surface),
                    delimiter = delimiter,
                    firstRowHeaders = surface.firstRowHeaders,
                    maxRows = MAX_STORED_ROWS,
                )
            }
        } else {
            AiveSurfaceTable(emptyList())
        }
        val allRows = existing.rows + mutation.rows
        require(allRows.size <= MAX_STORED_ROWS) {
            "Spreadsheet surface ${surface.alias} exceeds the $MAX_STORED_ROWS row storage limit"
        }
        val columns = DelimitedTableCodec.columnsFor(existing.columns, allRows)
        if (format == SpreadsheetFormat.Xlsx) {
            writeSpreadsheetBytes(
                surface,
                XlsxCodec.serialize(columns, allRows, surface.firstRowHeaders),
            )
        } else {
            val serialized = DelimitedTableCodec.serialize(columns, allRows, delimiter, surface.firstRowHeaders)
            require(serialized.encodeToByteArray().size <= MAX_SPREADSHEET_BYTES) {
                "Spreadsheet surface ${surface.alias} exceeds ${MAX_SPREADSHEET_BYTES / 1024 / 1024} MiB after mutation"
            }
            writeSpreadsheetText(surface, serialized)
        }
    }

    private suspend fun applySql(
        surface: RoleSurface.Sql,
        mutation: AiveSurfaceMutation,
    ) = withContext(Dispatchers.IO) {
        require(mutation.operation == AiveSurfaceMutationOperation.ExecuteSql) {
            "SQL surface ${surface.alias} only accepts ExecuteSql mutations"
        }
        val statement = requireNotNull(mutation.sql)?.trim().orEmpty()
        require(statement.isNotEmpty()) { "SQL mutation for ${surface.alias} is blank" }
        require(statement.length <= MAX_SQL_MUTATION_CHARS) {
            "SQL mutation exceeds $MAX_SQL_MUTATION_CHARS characters"
        }
        require(surface.source is SqlDatabaseSource.AppDatabase) {
            "Only app-owned SQLite databases may be mutated"
        }
        val opened = openSqlite(surface.source, writable = true)
        try {
            val connection = opened.connection
            connection.autoCommit = false
            try {
                connection.createStatement().use { it.execute(statement) }
                connection.commit()
            } catch (failure: Throwable) {
                runCatching { connection.rollback() }
                throw failure
            }
        } finally {
            runCatching { opened.connection.close() }
        }
    }

    private suspend fun readSpreadsheetText(surface: RoleSurface.Spreadsheet): String =
        when (val source = surface.source) {
            is SpreadsheetSource.AppFile -> withContext(Dispatchers.IO) {
                val file = spreadsheetFile(source.name, surface)
                if (file.exists()) file.readText() else ""
            }
            is SpreadsheetSource.Inline -> source.text
            is SpreadsheetSource.DocumentUri -> withContext(Dispatchers.IO) {
                documentFile(source.uri).takeIf { it.isFile }?.readText()
                    ?: error("Unable to open spreadsheet document URI")
            }
            is SpreadsheetSource.Https -> {
                require(source.url.startsWith("https://", ignoreCase = true)) {
                    "Spreadsheet network sources must use HTTPS"
                }
                httpClient.get(source.url).boundedBodyText()
            }
            is SpreadsheetSource.GoogleSheet -> {
                require(source.spreadsheetId.isNotBlank()) { "Google Sheet ID is required" }
                httpClient.get(
                    "https://docs.google.com/spreadsheets/d/${source.spreadsheetId}/export?format=csv&gid=${source.gid.ifBlank { "0" }}",
                ).boundedBodyText()
            }
        }

    private suspend fun readSpreadsheetBytes(surface: RoleSurface.Spreadsheet): ByteArray =
        when (val source = surface.source) {
            is SpreadsheetSource.AppFile -> withContext(Dispatchers.IO) {
                val file = spreadsheetFile(source.name, surface)
                if (file.exists()) file.readBytes() else XlsxCodec.serialize(emptyList(), emptyList(), surface.firstRowHeaders)
            }
            is SpreadsheetSource.DocumentUri -> withContext(Dispatchers.IO) {
                documentFile(source.uri).takeIf { it.isFile }?.readBytes()
                    ?: error("Unable to open spreadsheet document URI")
            }
            is SpreadsheetSource.Https -> {
                require(source.url.startsWith("https://", ignoreCase = true)) {
                    "Spreadsheet network sources must use HTTPS"
                }
                httpClient.get(source.url).boundedBytes()
            }
            is SpreadsheetSource.GoogleSheet ->
                readSpreadsheetText(surface).encodeToByteArray()
            is SpreadsheetSource.Inline ->
                source.text.encodeToByteArray()
        }

    private fun writeSpreadsheetBytes(
        surface: RoleSurface.Spreadsheet,
        bytes: ByteArray,
    ) {
        when (val source = surface.source) {
            is SpreadsheetSource.AppFile -> {
                val file = spreadsheetFile(source.name, surface)
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
            }
            is SpreadsheetSource.DocumentUri -> documentFile(source.uri).writeBytes(bytes)
            is SpreadsheetSource.Inline,
            is SpreadsheetSource.Https,
            is SpreadsheetSource.GoogleSheet,
            -> error("Spreadsheet source ${source::class.simpleName} is read-only")
        }
    }

    private fun writeSpreadsheetText(
        surface: RoleSurface.Spreadsheet,
        text: String,
    ) {
        when (val source = surface.source) {
            is SpreadsheetSource.AppFile -> {
                val file = spreadsheetFile(source.name, surface)
                file.parentFile?.mkdirs()
                file.writeText(text)
            }
            is SpreadsheetSource.DocumentUri -> documentFile(source.uri).writeText(text)
            is SpreadsheetSource.Inline,
            is SpreadsheetSource.Https,
            is SpreadsheetSource.GoogleSheet,
            -> error("Spreadsheet source ${source::class.simpleName} is read-only")
        }
    }

    private fun resolveSpreadsheetFormat(surface: RoleSurface.Spreadsheet): SpreadsheetFormat {
        if (surface.source is SpreadsheetSource.GoogleSheet) return SpreadsheetFormat.Csv
        require(surface.source !is SpreadsheetSource.Inline || surface.format != SpreadsheetFormat.Xlsx) {
            "Inline spreadsheets cannot use XLSX format"
        }
        return when (surface.format) {
            SpreadsheetFormat.Csv -> SpreadsheetFormat.Csv
            SpreadsheetFormat.Tsv -> SpreadsheetFormat.Tsv
            SpreadsheetFormat.Xlsx -> SpreadsheetFormat.Xlsx
            SpreadsheetFormat.Auto -> when (val source = surface.source) {
                is SpreadsheetSource.AppFile -> when {
                    source.name.endsWith(".xlsx", ignoreCase = true) -> SpreadsheetFormat.Xlsx
                    source.name.endsWith(".tsv", ignoreCase = true) -> SpreadsheetFormat.Tsv
                    else -> SpreadsheetFormat.Csv
                }
                is SpreadsheetSource.DocumentUri -> when {
                    source.uri.substringBefore('?').endsWith(".xlsx", ignoreCase = true) -> SpreadsheetFormat.Xlsx
                    source.uri.substringBefore('?').endsWith(".tsv", ignoreCase = true) -> SpreadsheetFormat.Tsv
                    else -> SpreadsheetFormat.Csv
                }
                is SpreadsheetSource.Https -> when {
                    source.url.substringBefore('?').endsWith(".xlsx", ignoreCase = true) -> SpreadsheetFormat.Xlsx
                    source.url.substringBefore('?').endsWith(".tsv", ignoreCase = true) -> SpreadsheetFormat.Tsv
                    else -> SpreadsheetFormat.Csv
                }
                is SpreadsheetSource.GoogleSheet -> SpreadsheetFormat.Csv
                is SpreadsheetSource.Inline ->
                    if (source.text.lineSequence().firstOrNull().orEmpty().count { it == '\t' } >
                        source.text.lineSequence().firstOrNull().orEmpty().count { it == ',' }
                    ) SpreadsheetFormat.Tsv else SpreadsheetFormat.Csv
            }
        }
    }

    private fun spreadsheetFile(
        name: String,
        surface: RoleSurface.Spreadsheet,
    ): File {
        val safe = safeFileName(name)
        val extension = when (resolveSpreadsheetFormat(surface)) {
            SpreadsheetFormat.Tsv -> ".tsv"
            SpreadsheetFormat.Xlsx -> ".xlsx"
            SpreadsheetFormat.Csv,
            SpreadsheetFormat.Auto,
            -> ".csv"
        }
        val fileName = if (
            safe.endsWith(".csv", true) ||
            safe.endsWith(".tsv", true) ||
            safe.endsWith(".xlsx", true)
        ) safe else safe + extension
        return File(spreadsheetRoot, fileName)
    }

    /** A document URI the keeper picked on this computer: a `file:` URI or a plain path. Nothing else is opened. */
    private fun documentFile(uri: String): File {
        val trimmed = uri.trim()
        require(trimmed.isNotEmpty()) { "Document URI is blank" }
        val scheme = if (trimmed.length > 1 && trimmed[1] == ':') null else runCatching { URI(trimmed).scheme }.getOrNull()
        return when {
            scheme == null -> File(trimmed)
            scheme.equals("file", ignoreCase = true) -> File(URI(trimmed))
            else -> error("Unsupported document location: only file paths can be opened on this computer")
        }
    }

    private class OpenedSqlite(val connection: Connection, val temporaryCopy: File?)

    private fun openSqlite(
        source: SqlDatabaseSource,
        writable: Boolean,
    ): OpenedSqlite = when (source) {
        is SqlDatabaseSource.AppDatabase -> {
            val name = safeFileName(source.name).let {
                if (it.endsWith(".db", true) || it.endsWith(".sqlite", true)) it else "$it.db"
            }
            require(!isReservedAppDatabaseName(name)) {
                "Database '$name' belongs to the app's own stores and cannot be used by a role surface"
            }
            databaseRoot.mkdirs()
            val file = File(databaseRoot, name)
            if (writable) {
                OpenedSqlite(connect(file, readOnly = false), null)
            } else {
                // A surface read before anything wrote to it sees an empty database, as on Android.
                if (!file.exists()) connect(file, readOnly = false).close()
                OpenedSqlite(connect(file, readOnly = true), null)
            }
        }
        is SqlDatabaseSource.DocumentUri -> {
            require(!writable) { "Document-URI SQLite databases are read-only" }
            // Each open copies the whole database; the copy is deleted when the query is done, and stale copies from
            // a crashed run are swept here.
            val staleBefore = System.currentTimeMillis() - STALE_SQL_COPY_MILLIS
            val temporaryDirectory = File(System.getProperty("java.io.tmpdir"))
            temporaryDirectory.listFiles { f -> f.name.startsWith("aive-sql-") && f.lastModified() < staleBefore }
                ?.forEach { runCatching { it.delete() } }
            val original = documentFile(source.uri)
            require(original.isFile) { "Unable to open SQLite document URI" }
            val temp = File.createTempFile("aive-sql-", ".db")
            try {
                original.inputStream().use { input -> temp.outputStream().use(input::copyTo) }
                OpenedSqlite(connect(temp, readOnly = true), temp)
            } catch (failure: Throwable) {
                temp.delete()
                throw failure
            }
        }
    }

    private fun connect(file: File, readOnly: Boolean): Connection {
        val properties = Properties()
        // sqlite-jdbc's open_mode pragma: 1 is SQLITE_OPEN_READONLY, so a write fails in the engine itself.
        if (readOnly) properties.setProperty("open_mode", "1")
        return DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}", properties)
    }

    private fun ResultSet.cellAsString(index: Int): String? {
        val value = getObject(index) ?: return null
        return if (value is ByteArray) value.joinToString("") { byte -> "%02x".format(byte) } else getString(index)
    }

    private fun mutationMarker(mutationKey: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(mutationKey.encodeToByteArray())
        return File(mutationRoot, digest.joinToString("") { "%02x".format(it) })
    }

    private fun writeMarker(marker: File) {
        marker.parentFile?.mkdirs()
        marker.writeText("applied")
    }

    private fun SpreadsheetSource.surfaceSourceLabel(): String = when (this) {
        is SpreadsheetSource.AppFile -> "app-file"
        is SpreadsheetSource.Inline -> "inline"
        is SpreadsheetSource.DocumentUri -> "document-uri"
        is SpreadsheetSource.Https -> "https"
        is SpreadsheetSource.GoogleSheet -> "google-sheet"
    }

    private fun SqlDatabaseSource.surfaceSourceLabel(): String = when (this) {
        is SqlDatabaseSource.AppDatabase -> "app-database"
        is SqlDatabaseSource.DocumentUri -> "document-uri"
    }

    private fun safeFileName(value: String): String =
        value.trim()
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .take(160)
            .ifBlank { "surface" }

    companion object {
        private const val MAX_SPREADSHEET_BYTES = 5 * 1024 * 1024
        private const val MAX_STORED_ROWS = 10_000
        private const val MAX_MUTATION_ROWS = 2_000
        private const val MAX_SQL_MUTATION_CHARS = 100_000
        private const val STALE_SQL_COPY_MILLIS = 10L * 60L * 1000L

        fun defaultRoot(): File = File(System.getProperty("user.home").orEmpty(), ".aive/role-surfaces")
    }
}

/**
 * The app's own databases (workflows, memory banks, procedures) all start with `aive`. A role surface keeps its
 * databases in a folder of its own, but may still never open a name that looks like one of the app's stores.
 */
internal fun isReservedAppDatabaseName(name: String): Boolean =
    name.trim().lowercase().startsWith("aive")
