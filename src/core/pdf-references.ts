import type { PageText } from "../types";
import { pdfAnalyzedLines, type PdfStructure } from "./pdf-analysis";

type StatementKind = Exclude<PdfStructure["kind"], "proof" | "remark">;
export interface NumberedReference {
  number: string;
  kind?: StatementKind;
}

const kinds: Record<string, StatementKind> = {
  定理: "theorem", theorem: "theorem", 命题: "proposition", 命題: "proposition", proposition: "proposition",
  引理: "lemma", lemma: "lemma", 推论: "corollary", 推論: "corollary", corollary: "corollary",
  定义: "definition", 定義: "definition", definition: "definition", 例题: "example", 例題: "example", example: "example",
};
const labels = Object.keys(kinds).join("|");
const number = String.raw`\d+(?:\s*\.\s*\d+)*`;
const labelOnly = new RegExp("^(?:" + labels + ")[:：]?$", "i");
const heading = new RegExp(String.raw`^\s*(?:[#*【〔\[（(]+\s*)?(${labels})\s*[:：]?\s*[（(]?\s*(${number})`, "i");

// OCR frequently separates the digits with a centre dot or Chinese full stop.
// Restrict substitutions to numeric separators. Keep the original page text for citations.
export function normalizedReferenceText(text: string): string {
  return text.normalize("NFKC").replace(/(\d)\s*[·•。∙⋅]\s*(?=\d)/g, "$1.");
}

export function requestedPageRange(question: string) {
  const pages = new Set<number>();
  const pattern = /第\s*(\d+)(?:\s*页?\s*(?:[-–—~至到])\s*第?\s*(\d+))?\s*页|\b(?:pages?\s+|pp?\.\s*)(\d+)(?:\s*[-–—~]\s*(\d+))?\b(?!\.\d)/gi;
  for (const match of question.normalize("NFKC").matchAll(pattern)) {
    const first = Number(match[1] ?? match[3]);
    const last = Number(match[2] ?? match[4] ?? first);
    if (!Number.isSafeInteger(first) || !Number.isSafeInteger(last) || first < 1 || last < first) continue;
    for (let n = first; n <= last && pages.size <= 6; n++) pages.add(n);
    if (pages.size > 6) break;
  }
  return { pages: [...pages].slice(0, 6), truncated: pages.size > 6 };
}

export function explicitPageReferences(question: string): number[] {
  return requestedPageRange(question).pages;
}

export function numberedReferences(question: string): NumberedReference[] {
  const pattern = new RegExp(String.raw`(?:((?:${labels}|公式|等式|式|equation|eq\.?))\s*[:：]?[ (]*(${number}))|(?<![\d.])(\d+(?:\s*\.\s*\d+){2,})(?!\d|\.\d)`, "gi");
  const found = new Map<string, NumberedReference>();
  for (const [, label, labelled, bare] of normalizedReferenceText(question).matchAll(pattern)) {
    const kind = label ? kinds[label.toLowerCase()] : undefined;
    if (label && !kind) continue;
    const number = (labelled ?? bare).replace(/\s+/g, "");
    const previous = found.get(number);
    if (!previous || (!previous.kind && kind)) found.set(number, { number, kind });
  }
  return [...found.values()].slice(0, 6);
}

export function searchablePageText(page: PageText): string {
  const analyzed = page.analysis && pdfAnalyzedLines(page);
  if (analyzed?.lines.length) return analyzed.lines.map(line => line.corrected).join("\n");
  return page.status === "ready" ? page.text : "";
}

export function rawStatementPages(pages: readonly PageText[], reference: NumberedReference): PageText[] {
  return pages.filter(page => {
    const lines = normalizedReferenceText(searchablePageText(page)).split(/\r?\n/);
    return lines.some((line, index) => {
      // Remove OCR spacing inside a Chinese label, not the space between a
      // heading and a following number ("Theorem 2.4.15  Let 2 ...").
      let title = line.trim().replace(/([\u3400-\u9fff])[ \t]+(?=[\u3400-\u9fff])/g, "$1");
      if (labelOnly.test(title)) title += lines[index + 1]?.trim() ?? "";
      const match = heading.exec(title);
      return match && (!reference.kind || kinds[match[1].toLowerCase()] === reference.kind) &&
        match[2].replace(/\s+/g, "") === reference.number;
    });
  });
}
