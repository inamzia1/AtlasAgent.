package com.atlas.sovereign

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.atlas.sovereign.core.*
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Single-device working tree. The asset is the exact input to the current build. */
class Project(private val context: Context, name: String = "atlas-studio.db") :
    SQLiteOpenHelper(context, name, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE revision (id INTEGER PRIMARY KEY, path TEXT NOT NULL, base TEXT NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE INDEX files ON revision(path,base,id)")
        db.execSQL("CREATE TABLE lesson (id INTEGER PRIMARY KEY, title TEXT, body TEXT, origin TEXT, UNIQUE(title,body,origin))")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    private val base by lazy {
        val files=sortedMapOf<String,String>()
        ZipInputStream(context.assets.open("project.zip").buffered()).use { input ->
            while (true) {
                val e=input.nextEntry ?: break
                if (e.isDirectory) continue
                require(e.name.split('/').none { it.isBlank() || it == ".." || it == "." })
                files[e.name]=input.readBytes().toString(Charsets.UTF_8)
            }
        }
        check(CodeTools.CUSTOM in files && CodeTools.FUNCTIONS in files)
        files
    }
    val files get() = base.keys.filter { it.endsWith(".kt") }.sortedBy { it.substringAfterLast('/') }
    private fun version(path: String) = CodeTools.digest(base.getValue(path))
    private fun latest(db: SQLiteDatabase, path: String): String? =
        db.rawQuery("SELECT body FROM revision WHERE path=? AND base=? ORDER BY id DESC LIMIT 1",
            arrayOf(path,version(path))).use { if (it.moveToFirst()) it.getString(0) else null }
    fun read(path: String) = latest(readableDatabase,path) ?: base.getValue(path)
    fun undoable(path: String) = latest(readableDatabase,path) != null
    private fun transaction(block: (SQLiteDatabase) -> Unit) {
        val db=writableDatabase
        db.beginTransaction()
        try { block(db);db.setTransactionSuccessful() } finally { db.endTransaction() }
    }
    fun save(path: String, expected: String, content: String) {
        require(path in files && content.length in 1..100000 && content.isNotBlank() && '\u0000' !in content)
        if (path == CodeTools.CUSTOM) CodeTools.readPairs(content)
        transaction { db ->
            check(read(path)==expected) { "The file changed. Reopen it before editing." }
            require(content!=expected) { "No changes to save." }
            db.insertOrThrow("revision",null, ContentValues().apply{
                put("path",path);put("base",version(path));put("body",content)
            })
            db.execSQL("DELETE FROM revision WHERE path=? AND id NOT IN (SELECT id FROM revision WHERE path=? ORDER BY id DESC LIMIT 12)",arrayOf(path,path))
        }
    }
    fun undo(path: String, expected: String): String {
        transaction { db ->
            check(read(path)==expected && undoable(path)) { "No matching revision to undo." }
            db.execSQL("DELETE FROM revision WHERE id=(SELECT MAX(id) FROM revision WHERE path=? AND base=?)",
                arrayOf(path,version(path)))
        }
        return read(path)
    }
    // Only literal reply strings are interpreted. Kotlin is never dynamically loaded.
    fun liveReply(text: String): String? {
        val source = latest(readableDatabase,CodeTools.CUSTOM)
        val entries=if (source==null) CustomReplies.entries else CodeTools.readPairs(source)
        return CodeTools.reply(entries,text)
    }
    fun export(stream: OutputStream) {
        val snapshot = linkedMapOf<String,String>()
        transaction { for ((path,original) in base) snapshot[path]=if(path.endsWith(".kt")) read(path) else original }
        ZipOutputStream(stream.buffered()).use { zip ->
            snapshot.forEach { (path,body) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
        }
    }
    fun lessons(): List<Lesson> = readableDatabase.rawQuery("SELECT title,body,origin FROM lesson ORDER BY id DESC LIMIT 2200",null)
        .use { c -> buildList { while (c.moveToNext()) add(Lesson(c.getString(0),c.getString(1),c.getString(2))) } }
    private fun add(db: SQLiteDatabase, value: Lesson) {
        db.insertWithOnConflict("lesson",null,ContentValues().apply {
            put("title",value.title);put("body",value.body);put("origin",value.origin)
        },SQLiteDatabase.CONFLICT_IGNORE)
    }
    fun teach(note: String, failed: Boolean = false) {
        require(note.trim().length in 3..850) { "Use 3–850 characters for a lesson." }
        val body=note.trim()
        val prefix=if(failed) "Avoid" else "Remember"
        transaction { db ->
            add(db,Lesson(prefix+" · "+body.lineSequence().first().take(52),body,"mine"))
            db.execSQL("DELETE FROM lesson WHERE origin='mine' AND id NOT IN (SELECT id FROM lesson WHERE origin='mine' ORDER BY id DESC LIMIT 2000)")
        }
    }
    fun replaceWeb(slug: String, entries: List<Lesson>) {
        val origin=StudyTopics.url(slug)
        require(entries.isNotEmpty() && entries.all { it.origin == origin })
        transaction { db ->
            db.delete("lesson","origin=?",arrayOf(origin))
            entries.forEach { add(db,it) }
        }
    }
    fun forget(lesson: Lesson) {
        writableDatabase.delete("lesson","title=? AND body=? AND origin=?",arrayOf(lesson.title,lesson.body,lesson.origin))
    }
    fun forgetWeb() { writableDatabase.delete("lesson","origin<>?",arrayOf("mine")) }
}
