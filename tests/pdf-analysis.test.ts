import { describe, expect, it } from "vitest";
import { buildContext } from "../src/core/context";
import { pageEvidenceBlocks } from "../src/core/evidence-blocks";
import { referenceQuery, referenceStatementPages, selectEvidence, statementLookup } from "../src/core/evidence-retrieval";
import { applicablePdfAnalysis, parsePdfAnalysis, pdfAnalysisPrompt } from "../src/core/pdf-analysis";
import { DEFAULT_TEMPLATES } from "../src/core/templates";
import type { Note, PageText, Project } from "../src/types";

function page(page: number, text: string): PageText {
  return { page, text, source: "native", status: text ? "ready" : "empty", width: 100, height: 120,
    words: text ? text.split("\n").map((text, i) => ({ text, rect: [5, i * 10, 80, i * 10 + 8] })) : [] };
}
const statement = "定理2.4.15 两个凸棠可以分离。";
const proof = "证：用泛函构造超平面。";
const continued = "再由连续性得到 f(y)Bf(z)。";
const pages = [
  page(150, [statement, proof].join("\n")),
  page(151, [continued, "接下来讨论其他定理。"].join("\n")),
  page(152, "原来的选区。式 (2.4.15)"),
];

const artifact = {
  pages: [
    { page: 150, corrections: [{ line: 1, original: statement, text: "定理2.4.15 两个凸集可以分离。" },
      { line: 2, original: "其他页上的文字", text: "不可接受" }], transcript: [], structures: [
      { kind: "theorem", number: "2.4.15", title: "凸集分离", firstLine: 1, lastLine: 1 },
      { kind: "proof", number: "2.4.15", firstLine: 2, lastLine: 2, continuesOnNext: true },
      { kind: "theorem", number: "2.4.16", firstLine: 2, lastLine: 3 },
    ] },
    { page: 151, corrections: [{ line: 1, original: continued, text: "再由连续性得到 f(y)≤f(z)。" }], transcript: [],
      structures: [{ kind: "proof", number: "2.4.15", firstLine: 1, lastLine: 1, continuesFromPrevious: true }] },
  ],
};
const parsed = parsePdfAnalysis(JSON.stringify(artifact), pages, [150, 151]);
const annotated = pages.map(source => ({
  ...source, analysis: parsed.find(result => result.page === source.page)?.analysis,
}));

describe("AI PDF analysis", () => {
  it("prompts for page-scoped line numbers, text corrections, and cross-page boundaries", () => {
    const prompt = pdfAnalysisPrompt(pages, [151]);
    expect(prompt).toContain('"page":150,"target":false');
    expect(prompt).toContain('"page":151,"target":true');
    expect(prompt).toContain('continuesFromPrevious');
    expect(prompt).toContain('只在原图能确认');
  });

  it("checks original lines and bounds, leaving the searchable source reversible", () => {
    expect(parsed[0].analysis.corrections).toHaveLength(1);
    expect(parsed[0].analysis.structures.map(item => item.kind)).toEqual(["theorem", "proof"]);
    expect(pages[0].text).toContain("凸棠");
    const theorem = pageEvidenceBlocks(annotated[0]).find(b => b.structure?.kind === "theorem");
    expect(theorem?.text).toContain("凸集");
    expect(theorem?.rects).toEqual([[5, 0, 80, 8]]);
    expect(applicablePdfAnalysis({ ...annotated[0], text: "原页已重新提取" })).toBeUndefined();
  });

  it("pulls a named theorem and its proof continuation before general keyword ranking", () => {
    const note = { anchor: { page: 152, quote: "原来的选区。", rects: [] } } as unknown as Note;
    const project = { pages: annotated } as Project;
    const evidence = selectEvidence(project, note, "2.4.15 是怎么证明的？");
    expect(evidence.map(block => [block.page, block.role])).toEqual([[150, "theorem"], [150, "proof"], [151, "proof"]]);
    expect(evidence[2].text).toContain("f(y)≤f(z)");
    expect(evidence[2].text).not.toContain("接下来");
    expect(selectEvidence(project, note, "比 ２.４.１５ 强在哪里？").map(block => [block.page, block.role]))
      .toEqual([[150, "theorem"], [150, "proof"], [151, "proof"]]);
    expect(selectEvidence(project, note, "式 (2.4.15) 的右边是什么？").some(block => block.structure?.kind === "theorem")).toBe(false);
  });

  it("adds image-only transcription to retrieval/coverage and rejects a missing output page", () => {
    const source = page(1, "");
    const answer = { pages: [{ page: 1, corrections: [], structures: [], transcript: ["转写出的一整行"] }] };
    const [result] = parsePdfAnalysis(JSON.stringify(answer), [source], [1]);
    const corrected = { ...source, analysis: result.analysis };
    expect(pageEvidenceBlocks(corrected).map(block => block.text)).toContain("转写出的一整行");
    const template = DEFAULT_TEMPLATES[0];
    const note = { anchor: { page: 1, quote: "", rects: [] }, inheritedHistory: [], messages: [], draftAssetIds: [] } as unknown as Note;
    const project = { pages: [corrected], document: { name: "scan.pdf", pageCount: 1 }, assets: [] } as unknown as Project;
    expect(buildContext({ project, note, template, question: "转写出的一整行" }).coverage).toContain("1/1");
    expect(() => parsePdfAnalysis('{"pages":[]}', [source], [1])).toThrow("缺少目标页面");
  });
});

describe("prioritizing an explicitly referenced PDF page or statement", () => {
  const note = { anchor: { page: 152, quote: "原来的选区。", rects: [] }, inheritedHistory: [], messages: [], draftAssetIds: [] } as unknown as Note;
  const template = DEFAULT_TEMPLATES[0];
  const project = { pages, document: { name: "analysis.pdf", pageCount: 180 }, assets: [] } as unknown as Project;

  it("finds the raw statement two pages away and keeps its next page for the proof", () => {
    const references = [...pages, page(153, "我们沿用定理 2.4.15 的记号。"), page(154, "式（2.4.15）")];
    const question = "比 ２．４．１５ 强在哪里？";
    expect(referenceStatementPages(references, question, 153)).toEqual([150]);
    const evidence = selectEvidence({ ...project, pages: references }, note, question);
    expect(evidence.slice(0, 2).map(block => block.page)).toEqual([150, 151]);
    expect(evidence[0].text).toContain(proof);
    expect(evidence[1].text).toContain(continued);
    expect(referenceStatementPages(references, "式 (2.4.15) 的右边是什么？", 153)).toEqual([]);
    expect(referenceStatementPages(references, "2.43 倍吗？", 153)).toEqual([]);
  });

  it("includes requested pages and reports missing text explicitly", () => {
    const result = buildContext({
      project: { ...project, pages: [...pages, page(153, "")] }, note, template,
      question: "结合第 150 页和第 153 页，解释这个条件。",
    });
    expect(result.sources[1].page).toBe(150);
    expect(result.sources[1].text).toContain(proof);
    expect(result.coverage).toContain("第 153 页暂无可检索文字");
    expect(result.prompt).toContain("【指定材料状态】");
  });

  it("retains referenced material before large older chat history", () => {
    const withHistory = { ...note, inheritedHistory: [{ role: "user", content: "旧上下文".repeat(3000) }] } as Note;
    const result = buildContext({ project, note: withHistory, template, question: "请看第 150 页。", budget: 5_000 });
    expect(result.sources[1]?.page).toBe(150);
    expect(result.history).toEqual([]);
  });
});

describe("whole-page retrieval and OCR references", () => {
  const template = DEFAULT_TEMPLATES[0];
  const note = { anchor: { page: 152, quote: "当且仅当", rects: [] }, inheritedHistory: [], messages: [], draftAssetIds: [] } as unknown as Note;
  const project = { pages: [
    { ...page(150, "前文\n定 理\n２ · ４。１５ 设 X 为赋范空间。\n证：构造分离超平面。"), source: "ocr" },
    page(151, "接上页。证明结束。"),
    page(152, "若 X 满足条件。\n\n当且仅当\n\n还需要验证逆命题。"),
    page(153, "我们沿用定理 2.4.15。\n式 (2.4.15) 是公式。"),
  ], document: { name: "书.pdf", pageCount: 200 }, assets: [] } as unknown as Project;
  it("brings in a split OCR heading and the continuation from a follow-up", () => {
    const child = { ...note, parentId: "n", branchQuote: "这比 2.4.15 更强" };
    const result = buildContext({ project, note: child, template, question: "强在哪里？" });
    expect(result.sources.map(s => s.page)).toEqual([152, 150, 151, 152]);
    expect(result.sources[1].text).toContain("分离超平面");
    expect(result.sources[1].label).toContain("OCR");
    expect(result.sources.at(-1)?.text).toContain("验证逆命题");
    expect(result.sources[2].text).toContain("证明结束");
  });
  it("prefers current references over inherited ones, and resolves bounded page ranges", () => {
    const child = { ...note, branchQuote: "对比 2.4.15" };
    const result = buildContext({ project, note: child, template, question: "对照第 151 到 152 页。" });
    expect(result.sources.slice(1, 3).map(s => s.page)).toEqual([151, 152]);
    expect(result.sources.filter(s => s.page === 152)).toHaveLength(2);
    expect(result.sources.map(s => s.label).join()).not.toContain("编号");
    expect(referenceStatementPages(project.pages, "式 (2.4.15) 与定理 2.4.1", 152)).toEqual([]);
  });
  it("uses a validated correction for a whole page and ignores a stale one", () => {
    const corrected = buildContext({ project: { ...project, pages: annotated }, note, template, question: "第 150 页" });
    expect(corrected.sources[1].text).toContain("凸集");
    const stale = { ...annotated[0], text: "已手动重识别" };
    expect(selectEvidence({ ...project, pages: [stale] }, note, "第 150 页")[0].text).toBe(stale.text);
  });
  it("uses nearby complete material, breaking equal keyword scores by distance", () => {
    const candidates = [page(1, "局部紧致性\n\n结尾甲"), page(151, "局部紧致性\n\n结尾乙"), project.pages[2]];
    const result = selectEvidence({ ...project, pages: candidates }, note, "局部紧致性");
    expect(result.map(b => b.page)).toEqual([152, 151, 1]);
    expect(result.every(b => b.text === candidates.find(p => p.page === b.page)!.text)).toBe(true);
  });
  it("keeps recent dialogue ahead of optional page matches and reports omitted targets", () => {
    const history = [{ role: "user", content: "我的上一问" }, { role: "assistant", content: "刚才的回答" }] as const;
    const withHistory = { ...note, inheritedHistory: [...history] };
    const large = { ...project, pages: [project.pages[2], page(151, "逆命题".repeat(1500))] };
    const result = buildContext({ project: large, note: withHistory, template, question: "这里的逆命题呢？", budget: 2400 });
    expect(result.history).toEqual(history);
    expect(result.sources.some(s => s.page === 151)).toBe(false);
    const omitted = buildContext({ project: large, note, template, question: "第 151 页", budget: 2400 });
    expect(omitted.prompt).toContain("未附第 151 页");
    expect(omitted.sources.some(s => s.page === 151)).toBe(false);
  });
  it("keeps other requested pages and recent dialogue when a single page cannot fit", () => {
    const history = [{ role: "user" as const, content: "紧致性" }, { role: "assistant" as const, content: "上一步" }];
    const large = { ...project, pages: [page(150, "正文".repeat(4000)), ...project.pages.slice(1)] };
    const result = buildContext({ project: large, note: { ...note, inheritedHistory: history }, template,
      question: "第 150 至 151 页", budget: 2400 });
    expect(result.history).toEqual(history);
    expect(result.sources.some(s => s.page === 151 && s.text.includes("证明结束"))).toBe(true);
    expect(result.sources.some(s => s.page === 150)).toBe(false);
    expect(result.coverage).toContain("未附第 150 页");
    expect(result.sources.map(s => s.id)).toEqual(result.sources.map((_, i) => "S" + (i + 1)));
  });
  it("stops nearby OCR after finding multiple numbers on the same page", () => {
    const records = [page(150, "Theorem 2.4.15  2 conditions are sufficient.\n定 理 2.4.16 第二条")];
    expect(statementLookup(records, "Compare 2.4.15 and 2.4.16.", 152))
      .toEqual({ statements: [150], unresolved: false });
    expect(statementLookup(records, "定理2.4.15和命题2.4.16", 152).unresolved).toBe(true);
  });
  it("reports a bounded explicit range and retains a quoted reference for a short follow-up", () => {
    const long = buildContext({ project, note, template, question: "解释第 150 至 180 页。" });
    expect(long.coverage).toContain("指定页超过 6 页");
    const short = buildContext({ project, note: { ...note, parentId: "q1",
      inheritedHistory: [{ role: "user", content: "2.4.15 的结论" }, { role: "assistant", content: "比较 9.9.9" }] },
      template, question: "这又是为什么？" });
    expect(short.sources[1].page).toBe(150);
    expect(short.coverage).not.toContain("9.9.9");
  });
  it("follows a short chain of bare questions without searching generated replies", () => {
    const inheritedHistory = [
      { role: "user" as const, content: "请解释定理 2.4.15" },
      { role: "assistant" as const, content: "比较 9.9.9" },
      { role: "user" as const, content: "为什么？" },
    ];
    for (const question of ["为什么？", "如何证？", "请再解释一下", "Why?"]) {
      const result = buildContext({ project, note: { ...note, inheritedHistory }, template, question });
      expect(result.sources.map(s => s.page)).toEqual([152, 150, 151, 152]);
      expect(result.coverage).not.toContain("9.9.9");
    }
  });
  it("keeps the nearest explicit reference and stops at topic changes or the history limit", () => {
    const initial = "定理 2.4.15";
    const question = "怎么证明？";
    expect(referenceQuery(question, "", [initial, "第 180 页", "为何？"])).toBe("第 180 页");
    expect(referenceQuery(question, "", [initial, "什么是紧算子？"])).toBe(question);
    expect(referenceQuery("其他空间的例子", "", [initial])).toBe("其他空间的例子");
    expect(referenceQuery("为什么紧算子有界？", "", [initial])).toBe("为什么紧算子有界？");
    expect(referenceQuery(question, "", [initial, "为何", "继续", "怎么理解", "为什么"])).toBe(question);
    expect(referenceQuery("第 149 页", "第 150 页", [initial])).toBe("第 149 页");
    expect(referenceQuery(question, "第 150 页", [initial])).toBe("第 150 页");
  });
  it("retains the complete anchor page alongside a three-page range", () => {
    const book = { ...project, pages: [page(149, "引言"), ...project.pages] };
    const result = buildContext({ project: book, note, template, question: "第 149 至 151 页" });
    expect(result.sources.map(s => s.page)).toEqual([152, 149, 150, 151, 152]);
    expect(result.sources.at(-1)?.text).toContain("验证逆命题");
  });
  it("finds the beginning of a selected proof continuation without an explicit number", () => {
    const onProof = { ...note, anchor: { page: 151, quote: "再由连续性", rects: [] } };
    const selected = selectEvidence({ ...project, pages: annotated }, onProof, "为什么成立？");
    expect(selected.map(b => [b.page, b.role])).toEqual([[150, "theorem"], [150, "proof"], [151, "proof"]]);
    expect(selected[2].text).toContain("f(y)≤f(z)");
  });
  it("recognizes traditional variants from Chinese OCR without rewriting the cited text", () => {
    const original = "命題2.4.18 设 X 为赋范空间。";
    const scanned = [page(152, original)];
    expect(referenceStatementPages(scanned, "命题 2.4.18", 150)).toEqual([152]);
    expect(scanned[0].text).toBe(original);
  });
  it("does not spend context on repeated running text, while keeping explicit requests", () => {
    const duplicated = Array.from({ length: 20 }, (_, i) =>
      page(130 + i, "泛函分析入门\n第 " + (130 + i) + " 页" + (i === 8 ? "\n谱半径的定义" : "")));
    const textbook = { ...project, pages: [...duplicated, project.pages[2]] };
    expect(selectEvidence(textbook, note, "泛函分析入门").map(b => b.page)).toEqual([152]);
    expect(selectEvidence(textbook, note, "泛函分析入门的谱半径").map(b => b.page)).toEqual([152, 138]);
    expect(selectEvidence(textbook, note, "泛函分析入门，第 143 页")[0].page).toBe(143);
  });
});
