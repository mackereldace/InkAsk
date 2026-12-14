import type { Anchor, Note, PageText, Project, Rect } from "../types";
import type { EvidenceBlock } from "./evidence-types";
import { anchorEvidenceBlocks, pageEvidenceBlocks } from "./evidence-blocks";
import { anchorFragments, anchorPage } from "./pdf-anchor";
import { pdfTextDigest } from "./pdf-analysis";
import { explicitPageReferences, requestedPageRange, numberedReferences, normalizedReferenceText, rawStatementPages, searchablePageText } from "./pdf-references";

const MAX_EVIDENCE = 3;
const common = new Set(["什么", "怎么", "如何", "这个", "那个", "一个", "这里", "后面", "使用", "条件", "问题", "请问", "解释", "中的", "的是", "什么是", "原文", "引用", "参考", "来源", "本次", "提供", "片段", "文档", "the", "and", "this", "that", "with", "from", "what", "how", "why", "is", "of", "to", "in", "on", "for", "as", "an"]);
const compact = (text: string) => text.normalize("NFKC").toLocaleLowerCase().replace(/[\s\p{P}\p{S}]+/gu, "");
// Evidence identity must retain operators and case: x+y and x-y are not duplicates.
const identity = (text: string) => text.normalize("NFKC").replace(/\s+/g, "");
function terms(text: string): Set<string> {
  const normalized = text.normalize("NFKC").toLocaleLowerCase();
  const result = new Set(normalized.match(/[a-z][a-z0-9_-]+/g) ?? []);
  for (const run of normalized.match(/[\u3400-\u9fff]+/g) ?? [])
    if (run.length > 1) for (let i = 0; i < run.length - 1; i++) result.add(run.slice(i, i + 2));
  return result;
}
function area(rect: Rect): number { return Math.max(0, rect[2] - rect[0]) * Math.max(0, rect[3] - rect[1]); }
function intersects(a: Rect, b: Rect): boolean {
  return Math.max(0, Math.min(a[2], b[2]) - Math.max(a[0], b[0])) * Math.max(0, Math.min(a[3], b[3]) - Math.max(a[1], b[1])) > Math.min(area(a), area(b)) * .1;
}
const imageQuery = (query: string) => /图片|原图|扫描|照片|图中|插图|figure|image|photo|scan/i.test(query);
const noteQuery = (query: string) => /笔误|注释|注解|存疑|错误|严谨|整理者|remark|errat/i.test(query);
function sectionIds(text: string): Set<string> {
  const value = text.normalize("NFKC"), found = new Set<string>();
  // Lower-case t1/t2 commonly denote arguments in formulas, not theorem IDs.
  for (const match of value.matchAll(/\bT\s*(\d+(?:\.\d+)*)\b/g)) found.add(`t${match[1]}`);
  for (const match of value.matchAll(/\btheorem\s*[.:：-]?\s*(\d+(?:\.\d+)*)\b/gi)) found.add(`t${match[1]}`);
  for (const match of value.matchAll(/定理\s*(\d+(?:\.\d+)*)/g)) found.add(`t${match[1]}`);
  return found;
}

/** Scores require content matches. Geometry and labels only strengthen real matches. */
export function rankEvidenceBlocks(blocks: readonly EvidenceBlock[], query: string, options: { anchor?: Anchor; includeCaptions?: boolean } = {}): { block: EvidenceBlock; score: number }[] {
  const wanted = terms(query), explicitSections = sectionIds(query);
  // A matching identifier alone is not evidence that the body supports a claim.
  for (const section of explicitSections) { wanted.delete(section); wanted.delete(section.replace(/^t/, "theorem")); }
  if (explicitSections.size) { wanted.delete("theorem"); wanted.delete("定理"); }
  if (!wanted.size) return [];
  const phrases = [...new Set((query.normalize("NFKC").toLocaleLowerCase().match(/[\u3400-\u9fff]{3,16}|[a-z][a-z0-9_-]{2,}/g) ?? []).filter((phrase) => !common.has(phrase)))];
  const frequencies = new Map<string, number>();
  // On a large textbook, retaining every page's entire vocabulary in the
  // embedded JS runtime can dwarf the prompt. Keep only actual query matches.
  const queryTerms = [...wanted];
  const matches = blocks.map(block => {
    const vocabulary = terms(block.text);
    const hits = queryTerms.filter(term => vocabulary.has(term));
    for (const term of hits) frequencies.set(term, (frequencies.get(term) ?? 0) + 1);
    return hits;
  });
  const count = Math.max(1, blocks.length), includeCaptions = options.includeCaptions ?? imageQuery(query);
  const output: { block: EvidenceBlock; score: number }[] = [];
  for (const [i, block] of blocks.entries()) {
    if (block.role === "marginal" || block.role === "heading" || (block.role === "caption" && !includeCaptions)) continue;
    let content = 0, informative = 0;
    for (const term of matches[i]) {
      const frequency = frequencies.get(term) ?? 0;
      // Running headers and repeated boilerplate cannot justify an extra page.
      // Explicit requests and the anchor do not depend on this ranking.
      const generic = common.has(term) || (count >= 8 && frequency >= count * .6);
      content += (generic ? .12 : 1) * (1 + Math.log(1 + count / (1 + frequency)));
      if (!generic) informative++;
    }
    if (!informative) continue;
    // Exact phrases matter more than isolated overlapping Chinese bigrams.
    const body = compact(block.text);
    const label = compact((block.section ?? "") + " " + block.label);
    for (const phrase of phrases) if (body.includes(phrase)) {
      content += Math.min(5, phrase.length * .65);
      if (label.includes(phrase)) content += .8;
    }
    // Mild length normalization prevents a long notes section winning by volume.
    content /= Math.sqrt(Math.max(1, block.text.length / 180));
    let score = content * (block.role === "note" ? (noteQuery(query) ? 1.1 : .38) : block.role === "caption" ? .55 : block.role === "theorem" || block.role === "definition" ? 1.1 : 1);
    if (explicitSections.size) {
      const sections = sectionIds(block.section || block.label);
      if ([...sections].some((section) => explicitSections.has(section))) score *= 1.55;
      else if (sections.size) score *= .28;
      else score *= .75;
    }
    const anchor = options.anchor && anchorPage(options.anchor, block.page);
    if (anchor && block.page === anchor.page) {
      score += .15;
      if (block.rects.some((a) => anchor.rects.some((b) => intersects(a, b)))) score += Math.min(3, content * .5);
    }
    if (score >= .7) output.push({ block, score });
  }
  return output.sort((a, b) => b.score - a.score || a.block.page - b.block.page || a.block.start - b.block.start || a.block.id.localeCompare(b.block.id));
}

/** Keep distinct same-page evidence, but never send nested windows as new sources. */
export function deduplicateEvidence(blocks: readonly EvidenceBlock[]): EvidenceBlock[] {
  const found: EvidenceBlock[] = [];
  for (const block of blocks) {
    const duplicate = found.findIndex((other) => {
      if (other.page !== block.page) return false;
      if (other.id === block.id || identity(other.text) === identity(block.text)) return true;
      const overlap = Math.max(0, Math.min(other.end, block.end) - Math.max(other.start, block.start));
      return overlap / Math.max(1, Math.min(other.end - other.start, block.end - block.start)) >= .85;
    });
    if (duplicate < 0) found.push(block);
    else if (block.end - block.start < (found[duplicate].end - found[duplicate].start) * .8) found[duplicate] = block;
  }
  return found;
}

const MAX_TARGETED_EVIDENCE = 6;
const needsProof = /证明|推导|为什么|为何|为啥|怎么证|如何证|凭什么|相比|比较|对比|区别|强在|弱在|更强|更弱|why|proof|prove|derive|compare|stronger|weaker|difference/i;

function numberedTargets(pages: readonly PageText[], question: string, anchor: number) {
  const references = numberedReferences(question);
  if (!references.length) return [];
  const structures = pages.filter(page => page.analysis).flatMap(page => pageEvidenceBlocks(page).filter(block => block.structure));
  const byDistance = <T extends { page: number }>(a: T, b: T) =>
    Math.abs(a.page - anchor) - Math.abs(b.page - anchor) || a.page - b.page;
  return references.map(reference => {
    const blocks = structures.filter(block => normalizedReferenceText(block.structure!.number).replace(/\s+/g, "") === reference.number);
    const statement = blocks.filter(block => {
      const structure = block.structure!;
      return structure.kind !== "proof" && structure.kind !== "remark" && !structure.continuesFromPrevious &&
        (!reference.kind || reference.kind === structure.kind);
    }).sort(byDistance)[0];
    const page = statement?.page ?? rawStatementPages(pages, reference).sort(byDistance)[0]?.page;
    return { number: reference.number, page, statement, blocks };
  });
}

export function statementLookup(pages: readonly PageText[], question: string, anchor: number) {
  const targets = numberedTargets(pages, question, anchor);
  return {
    statements: [...new Set(targets.flatMap(target => target.page === undefined ? [] : [target.page]))],
    unresolved: targets.some(target => target.page === undefined),
  };
}

export function referenceStatementPages(pages: readonly PageText[], question: string, anchor: number): number[] {
  return statementLookup(pages, question, anchor).statements;
}

function fullPage(page: PageText | undefined, label: string): EvidenceBlock | undefined {
  if (!page) return;
  const text = searchablePageText(page);
  if (!text.trim()) return;
  return { id: `p${page.page}:full:${pdfTextDigest(text)}`, page: page.page, text, start: 0, end: text.length,
    rects: [], role: "body", label: page.source === "ocr" ? label + " · OCR" : label };
}

function continuedParts(start: EvidenceBlock, matching: EvidenceBlock[]): EvidenceBlock[] {
  const parts = [start];
  while (parts.length < MAX_TARGETED_EVIDENCE) {
    const last = parts[parts.length - 1];
    if (!last.structure?.continuesOnNext) break;
    const next = matching.find(block => block.page === last.page + 1 &&
      block.structure?.kind === last.structure?.kind && block.structure?.continuesFromPrevious);
    if (!next) break;
    parts.push(next);
  }
  return parts;
}

// Bare follow-ups can omit both the number and a pronoun. Only look back
// through consecutive user follow-ups, never through generated answer text.
function continuesTopic(text: string): boolean {
  if (/这|那|其(?:中|条件|证明|结论|假设|逆命题)|上面|前者|后者|刚才|上述|\b(it|that|this|above)\b/i.test(text)) return true;
  const short = text.normalize("NFKC").toLowerCase().replace(/[\s?!.。…，,]+/gu, "");
  return /^(?:请问|请)?(?:再)?(?:为什么|为啥|为何|凭什么|为什么成立|怎么证(?:明)?|如何证(?:明)?|证明一下|怎么理解|怎么推导|怎么来的|怎么得出|强在哪(?:里)?|弱在哪(?:里)?|有什么区别|具体点|详细点|解释一下|继续|举个例子)(?:呢|啊|吗)?$/.test(short)
    || /^(?:why|how|howso|whyisthat|proveit|explain|pleaseexplain|gointodetail|continue)$/.test(short);
}

export function referenceQuery(question: string, quote?: string, previousQuestions: readonly string[] = []): string {
  const containsReference = (text: string) => explicitPageReferences(text).length || numberedReferences(text).length;
  if (containsReference(question)) return question;
  if (quote && containsReference(quote)) return quote;
  if (continuesTopic(question)) {
    for (const earlier of previousQuestions.slice(-4).reverse()) {
      if (containsReference(earlier)) return earlier;
      if (!continuesTopic(earlier)) break;
    }
  }
  return question;
}

export function targetedEvidence(project: Project, note: Note, question: string) {
  const previous = [...(note.inheritedHistory ?? []), ...(note.messages ?? [])]
    .filter(m => m.role === "user" && m.content.trim()).map(m => m.content);
  const lookup = referenceQuery(question, note.branchQuote, previous);
  const { pages: requested, truncated } = requestedPageRange(lookup);
  const targets = numberedTargets(project.pages, lookup, note.anchor.page);
  const missing: string[] = truncated ? ["指定页超过 6 页，本次只检索前 6 页"] : [];
  if (!requested.length && !targets.length) return { blocks: [] as EvidenceBlock[], missing };

  const pages = new Map(project.pages.map(page => [page.page, page]));
  const initial: EvidenceBlock[] = [];
  const continuation: EvidenceBlock[] = [];
  const compareOrProve = needsProof.test(question);
  for (const number of requested) {
    const block = fullPage(pages.get(number), "指定页全文");
    if (block) initial.push(block);
    else if (number > project.document.pageCount) missing.push(`第 ${number} 页超出 PDF 页数`);
    else missing.push(`第 ${number} 页暂无可检索文字`);
  }
  for (const { number, page, statement, blocks } of targets) {
    if (page === undefined) {
      missing.push(`暂未定位到编号 ${number} 的陈述`);
      continue;
    }
    const statementParts = statement ? continuedParts(statement, blocks) : [];
    const last = statementParts.at(-1);
    const proof = compareOrProve && last ? blocks.filter(block => block.structure?.kind === "proof" &&
      !block.structure.continuesFromPrevious && block.page <= last.page + 1 && (block.page > last.page || (block.page === last.page && block.start >= last.end)))
      .sort((a, b) => a.page - b.page || a.start - b.start)[0] : undefined;

    if (statement && (!compareOrProve || proof)) {
      initial.push(statement);
      continuation.push(...statementParts.slice(1));
      const proofParts = proof ? continuedParts(proof, blocks) : [];
      continuation.push(...proofParts);
      const tail = proofParts.at(-1) ?? last;
      if (tail?.structure?.continuesOnNext && tail.page < project.document?.pageCount) {
        const next = fullPage(pages.get(tail.page + 1), "跨页续文");
        if (next) continuation.push(next);
        else missing.push("第 " + (tail.page + 1) + " 页暂无可检索文字，无法核对续文");
      }
    } else {
      const body = fullPage(pages.get(page), `编号 ${number} 所在页全文`);
      const next = fullPage(pages.get(page + 1), "相邻页全文");
      if (body) initial.push(body);
      else if (statement) initial.push(statement);
      if (next) continuation.push(next);
      else if (compareOrProve && page < project.document?.pageCount) missing.push(`第 ${page + 1} 页暂无可检索文字，无法核对后续内容`);
    }
  }
  const ordered = [...initial, ...continuation];
  const fullPages = new Set(ordered.filter(block => block.id.includes(":full:")).map(block => block.page));
  const selected = ordered.filter(block => block.id.includes(":full:") || !fullPages.has(block.page));
  const deduped = new Map<string, EvidenceBlock>();
  for (const block of selected) if (!deduped.has(block.id)) deduped.set(block.id, block);
  if (deduped.size > MAX_TARGETED_EVIDENCE) missing.push("一次最多选取 6 份指定材料，部分续文未纳入");
  return { blocks: [...deduped.values()].slice(0, MAX_TARGETED_EVIDENCE), missing: [...new Set(missing)] };
}

export function selectEvidence(
  project: Project, note: Note, question: string, targeted = targetedEvidence(project, note, question),
): EvidenceBlock[] {
  const fragments = anchorFragments(note.anchor);
  const selected: EvidenceBlock[] = [];
  const pages = new Map(project.pages.map(page => [page.page, page]));
  const anchored = new Set(fragments.map(part => part.page));
  function add(block: EvidenceBlock | undefined) {
    if (!block || fragments.some(f => f.page === block.page && identity(f.quote) === identity(block.text))) return;
    if (selected.some(item => item.id === block.id ||
        (item.page === block.page && (!item.structure || !block.structure)))) return;
    selected.push(block);
  }
  // A hit can be halfway through a proof. Walk validated continuation
  // links in both directions before pairing it with the theorem.
  function includeStructure(hit: EvidenceBlock) {
    if (!hit.structure) { add(hit); return; }
    const id = normalizedReferenceText(hit.structure.number).replace(/\s+/g, "");
    const nearby: EvidenceBlock[] = [];
    for (let n = hit.page - 5; n <= hit.page + 5; n++) {
      const page = pages.get(n);
      if (page?.analysis) nearby.push(...pageEvidenceBlocks(page).filter(block =>
        block.structure && normalizedReferenceText(block.structure.number).replace(/\s+/g, "") === id));
    }
    let start = hit;
    while (start.structure?.continuesFromPrevious) {
      const previous = nearby.find(block => block.page === start.page - 1 && block.structure?.continuesOnNext &&
        block.structure.kind === start.structure?.kind);
      if (!previous) break;
      start = previous;
    }
    const parts = continuedParts(start, nearby);
    const last = parts[parts.length - 1];
    if (id && start.role === "proof") {
      const before = nearby.filter(block => ["theorem", "definition"].includes(block.role) &&
        !block.structure?.continuesFromPrevious && block.page <= start.page &&
        (block.page < start.page || block.end <= start.start));
      const parent = before.sort((a, b) => b.page - a.page || b.end - a.end)[0];
      if (parent) {
        const statement = continuedParts(parent, nearby);
        if (statement[statement.length - 1].page >= start.page - 1) statement.forEach(add);
      }
    }
    parts.forEach(add);
    if (id && start.role === "theorem" && needsProof.test(question)) {
      const proof = nearby.find(block => block.role === "proof" && !block.structure?.continuesFromPrevious &&
        (block.page === last.page + 1 || (block.page === last.page && block.start >= last.end)));
      if (proof) continuedParts(proof, nearby).forEach(add);
    }
  }
  targeted.blocks.forEach(add);
  // Explicit references can fill the normal keyword quota. Retain the
  // selection's full page when space remains, ahead of optional matches.
  if (selected.length >= MAX_TARGETED_EVIDENCE ||
      (selected.length >= MAX_EVIDENCE && selected.every(block => block.structure))) return selected;

  // A paragraph is a ranking hint, not a safe boundary for a mathematical argument.
  // Use the checked span if available, otherwise send the entire page as one unit.
  for (const fragment of fragments) {
    const page = pages.get(fragment.page);
    if (!page || selected.some(item => item.page === fragment.page)) continue;
    const local = page.analysis ? anchorEvidenceBlocks(page, fragment).filter(block => block.structure) : [];
    if (!local.length) add(fullPage(page, "选区所在页全文"));
    else local.forEach(includeStructure);
    if (selected.length >= MAX_TARGETED_EVIDENCE) return selected.slice(0, MAX_TARGETED_EVIDENCE);
  }
  if (selected.length >= MAX_EVIDENCE) return selected;
  const candidates: EvidenceBlock[] = [];
  for (const page of project.pages) {
    if (anchored.has(page.page) || selected.some(item => item.page === page.page)) continue;
    const block = fullPage(page, "相关页全文");
    if (!block) continue;
    if (page.analysis) candidates.push(...pageEvidenceBlocks(page).filter(hit => hit.structure));
    candidates.push(block);
  }
  const query = [question, note.branchQuote, note.anchor.quote].filter(Boolean).join("\n");
  const ranked = rankEvidenceBlocks(candidates, query).map(({ block, score }) => {
    const distance = Math.min(...fragments.map(f => Math.abs(f.page - block.page)));
    return { block, score: score * (.6 + .4 / (1 + distance / 3)) };
  }).sort((a, b) => b.score - a.score || a.block.page - b.block.page);
  const threshold = Math.max(1.5, (ranked[0]?.score ?? 0) * .4);
  for (const { block, score } of ranked) {
    if (score < threshold || selected.length >= MAX_EVIDENCE) break;
    includeStructure(block);
  }
  return selected.slice(0, MAX_TARGETED_EVIDENCE);
}
