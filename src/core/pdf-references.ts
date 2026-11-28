import type { PageText } from "../types";
import { applicablePdfAnalysis, type PdfStructure } from "./pdf-analysis";

type StatementKind = Exclude<PdfStructure["kind"], "proof" | "remark">;
export interface NumberedReference {
  number: string;
  kind?: StatementKind;
}

const kinds: Record<string, StatementKind> = {
  定理: "theorem", theorem: "theorem", 命题: "proposition", proposition: "proposition",
  引理: "lemma", lemma: "lemma", 推论: "corollary", corollary: "corollary",
  定义: "definition", definition: "definition", 例题: "example", example: "example",
};
const labels = Object.keys(kinds).join("|");
const number = String.raw`\d+(?:\s*\.\s*\d+)*`;
const heading = new RegExp(String.raw`^\s*(?:[#*【〔\[（(]+\s*)?(${labels})\s*[:：]?\s*[（(]?\s*(${number})`, "i");

export function explicitPageReferences(question: string): number[] {
  const normalized = question.normalize("NFKC");
  const pages = [...normalized.matchAll(/第\s*(\d+)\s*页|\b(?:page\s+|p\.\s*)(\d+)\b/gi)]
    .map(match => Number(match[1] ?? match[2]))
    .filter(page => Number.isSafeInteger(page) && page > 0);
  return [...new Set(pages)].slice(0, 6);
}

export function numberedReferences(question: string): NumberedReference[] {
  const pattern = new RegExp(String.raw`(?:((?:${labels}|公式|等式|式|equation|eq\.?))\s*[:：]?[ (]*(${number}))|(?<![\d.])(\d+(?:\s*\.\s*\d+){2,})(?![\d.])`, "gi");
  const found = new Map<string, NumberedReference>();
  for (const [, label, labelled, bare] of question.normalize("NFKC").matchAll(pattern)) {
    const kind = label ? kinds[label.toLowerCase()] : undefined;
    if (label && !kind) continue;
    const number = (labelled ?? bare).replace(/\s+/g, "");
    const previous = found.get(number);
    if (!previous || (!previous.kind && kind)) found.set(number, { number, kind });
  }
  return [...found.values()].slice(0, 6);
}

export function searchablePageText(page: PageText): string {
  if (page.status === "ready" && page.text.trim()) return page.text;
  return applicablePdfAnalysis(page)?.transcript.join("\n") ?? "";
}

export function rawStatementPages(pages: readonly PageText[], reference: NumberedReference): PageText[] {
  return pages.filter(page => searchablePageText(page).normalize("NFKC").split(/\r?\n/).some(line => {
    const match = heading.exec(line.replace(/[ \t]+/g, ""));
    return match && (!reference.kind || kinds[match[1].toLowerCase()] === reference.kind) &&
      match[2].replace(/\s+/g, "") === reference.number;
  }));
}
