package app.inkask.tablet

import android.content.Context
import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.QuickJSContext
import org.json.JSONArray
import org.json.JSONObject

internal class SharedReadingCore(context: Context) {
    private val script by lazy {
        QuickJSLoader.init()
        context.assets.open("reading-core.js").bufferedReader().use { it.readText() }
    }

    private fun readingNote(note: JSONObject): JSONObject {
        val current = JSONObject(note, arrayOf("id", "anchor", "parentId", "branchQuote"))
        current.put("draftAssetIds", note.optJSONArray("draftAssetIds") ?: JSONArray())
        current.put("inheritedHistory", note.optJSONArray("inheritedHistory") ?: JSONArray())
        current.put("messages", JSONArray(note.optJSONArray("messages").objects().map {
            JSONObject(it, arrayOf("id", "role", "content", "status")).put("assetIds", it.optJSONArray("assetIds") ?: JSONArray())
        }))
        return current
    }

    fun context(project: JSONObject, note: JSONObject, question: String, template: JSONObject): JSONObject {
        // Do not serialize every answer, pen stroke and backed-up text layer into QuickJS.
        val reading = JSONObject().put("document", project.getJSONObject("document"))
            .put("assets", project.optJSONArray("assets") ?: JSONArray())
            .put("pages", readingPages(project.getJSONArray("pages").objects()))
        return JSONObject(run("context", JSONObject().put("project", reading).put("note", readingNote(note))
            .put("question", question).put("template", template)))
    }

    private fun readingPages(pages: Collection<JSONObject>): JSONArray = JSONArray(pages.map { page ->
        val text = JSONObject(page, arrayOf("page", "text", "status", "source", "width", "height", "analysis"))
        // Unstructured retrieval ranks complete pages. Only annotated spans need individual boxes.
        text.put("words", if (page.has("analysis")) page.optJSONArray("words") ?: JSONArray() else JSONArray())
    })

    fun pdfReferences(
        question: String, pages: Collection<JSONObject> = emptyList(), anchor: Int = 1,
        quote: String? = null, previousQuestions: List<String> = emptyList(),
    ): JSONObject = JSONObject(run("pdfReferences", JSONObject().put("question", question)
        .put("pages", readingPages(pages)).put("anchor", anchor)
        .put("quote", quote).put("previousQuestions", JSONArray(previousQuestions))))

    fun pdfAnalysisPrompt(pages: List<JSONObject>, target: Int): String =
        run("pdfAnalysis", JSONObject().put("pages", JSONArray(pages)).put("targets", JSONArray(listOf(target))))

    fun parsePdfAnalysis(pages: List<JSONObject>, target: Int, response: String): JSONObject =
        JSONArray(run("pdfAnalysisResult", JSONObject().put("pages", JSONArray(pages))
            .put("targets", JSONArray(listOf(target))).put("response", response))).getJSONObject(0).getJSONObject("analysis")

    fun branch(project: JSONObject, parentId: String, messageId: String, anchor: JSONObject,
               template: JSONObject, id: String, createdAt: Long): JSONObject {
        val parent = project.optJSONArray("notes").objects().firstOrNull { it.optString("id") == parentId }
            ?: error("所选便签已不存在。")
        val source = JSONObject().put("notes", JSONArray().put(readingNote(parent)))
        return JSONObject(run("branch", JSONObject().put("project", source).put("parentId", parentId)
            .put("messageId", messageId).put("anchor", anchor).put("template", template)
            .put("id", id).put("createdAt", createdAt)))
    }

    fun citations(raw: String, sources: List<JSONObject>): JSONObject =
        JSONObject(run("citations", JSONObject().put("raw", raw).put("sources", JSONArray(sources))))

    fun preview(source: JSONObject, page: JSONObject?, anchor: JSONObject?, claim: String): JSONObject =
        JSONObject(run("preview", JSONObject().put("source", source).put("page", page)
            .put("anchor", anchor).put("claim", claim)))

    fun notes(project: JSONObject): JSONObject = JSONObject(run("notes", project))

    fun markdown(project: JSONObject): String = run("markdown", project)

    fun moveLibrary(items: List<LibraryItem>, folders: List<JSONObject>, membership: Map<String, String>,
                    target: String?): List<LibraryItem> {
        val request = JSONObject().put("items", JSONArray(items.map {
            JSONObject().put("id", it.id).put("kind", if (it.folder) "folder" else "document")
        })).put("folders", JSONArray(folders)).put("membership", JSONObject(membership)).put("target", target)
        return JSONArray(run("moveLibrary", request)).objects().map {
            LibraryItem(it.getString("id"), it.getString("kind") == "folder")
        }
    }

    private fun run(operation: String, input: JSONObject): String {
        val code = script
        val engine = QuickJSContext.create()
        try {
            engine.evaluate(code)
            val result = engine.evaluate("InkAskCore.$operation(${JSONObject.quote(input.toString())})")
            return result as? String ?: error("无法处理阅读数据。")
        } finally {
            engine.destroy()
        }
    }
}
