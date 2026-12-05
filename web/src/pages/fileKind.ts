export type FileKind = "image" | "pdf" | "text" | "docx" | "xlsx" | "none";

const IMAGE_EXT = new Set(["png", "jpg", "jpeg", "gif", "webp", "svg", "bmp", "avif"]);
const TEXT_EXT = new Set(["txt", "md", "csv", "json", "log", "xml"]);
const DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
const XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
const XLS_OLD_MIME = "application/vnd.ms-excel";

function extOf(name: string): string {
  const i = name.lastIndexOf(".");
  if (i <= 0 || i === name.length - 1) return "";
  return name.slice(i + 1).toLowerCase();
}

/**
 * Decide o modo de pré-visualização. O MIME gravado manda; a extensão
 * só entra quando o MIME está vazio ou genérico (octet-stream).
 */
export function classify(name: string, ctype: string): FileKind {
  const mime = (ctype ?? "").trim().toLowerCase();
  if (mime) {
    if (mime.startsWith("image/")) return "image";
    if (mime === "application/pdf") return "pdf";
    if (mime.startsWith("text/") || mime === "application/json") return "text";
    if (mime !== "application/octet-stream") return "none";
  }
  const ext = extOf(name);
  if (IMAGE_EXT.has(ext)) return "image";
  if (ext === "pdf") return "pdf";
  if (TEXT_EXT.has(ext)) return "text";
  return "none";
}

/**
 * Classificação para a seção Documentos: além de imagem/pdf/texto, distingue
 * Word (.docx) e Excel (.xlsx/.xls), que ganham preview próprio. Primeiro o
 * classify padrão (MIME manda); office só entra quando seria "none".
 */
export function classifyDoc(name: string, ctype: string): FileKind {
  const base = classify(name, ctype);
  if (base !== "none") return base;
  const mime = (ctype ?? "").trim().toLowerCase();
  const ext = extOf(name);
  if (mime === DOCX_MIME || ext === "docx") return "docx";
  if (mime === XLSX_MIME || mime === XLS_OLD_MIME || ext === "xlsx" || ext === "xls") return "xlsx";
  return "none";
}
