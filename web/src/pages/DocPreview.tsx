import { useEffect, useRef, useState, type ReactNode } from "react";
import { api } from "../api";
import type { DocFile } from "../types";

type Props = { doc: DocFile; onClose: () => void };

type Phase = "loading" | "error" | "ready";

const esc = (s: string) => s.replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c] ?? c));

/**
 * Preview in-page de Word (.docx) e Excel (.xlsx/.xls) na seção Documentos.
 * As bibliotecas (docx-preview / xlsx) entram por import dinâmico para não
 * pesarem no chunk inicial.
 */
export function DocPreview({ doc, onClose }: Props) {
  const [phase, setPhase] = useState<Phase>("loading");
  const [html, setHtml] = useState("");
  const [message, setMessage] = useState("");
  const closeRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    let cancelled = false;
    api.documentBytes(doc.id).then(async (blob) => {
      if (cancelled) return;
      try {
        const ext = doc.name.slice(doc.name.lastIndexOf(".") + 1).toLowerCase();
        let out = "";
        if (ext === "docx") {
          const { renderAsync } = await import("docx-preview");
          const holder = document.createElement("div");
          await renderAsync(blob, holder, undefined, { inWrapper: true, ignoreWidth: false });
          out = holder.innerHTML;
        } else {
          const XLSX = await import("xlsx");
          const wb = XLSX.read(await blob.arrayBuffer(), { type: "array" });
          if (!wb.SheetNames.length) throw new Error("planilha sem abas");
          out = wb.SheetNames
            .map((n) => '<h4 class="doc-preview-sheet">' + esc(n) + "</h4>" + XLSX.utils.sheet_to_html(wb.Sheets[n]))
            .join("");
        }
        if (cancelled) return;
        setHtml(out);
        setPhase("ready");
      } catch (e) {
        if (cancelled) return;
        setMessage(e instanceof Error ? e.message : "não foi possível visualizar o arquivo");
        setPhase("error");
      }
    }).catch((e) => {
      if (cancelled) return;
      setMessage(e instanceof Error ? e.message : "não carregou o arquivo");
      setPhase("error");
    });
    return () => { cancelled = true; };
  }, [doc]);

  useEffect(() => {
    const previous = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    closeRef.current?.focus();
    const onKey = (e: KeyboardEvent) => { if (e.key === "Escape") onClose(); };
    window.addEventListener("keydown", onKey);
    document.body.style.overflow = "hidden";
    return () => {
      window.removeEventListener("keydown", onKey);
      document.body.style.overflow = "";
      previous?.focus();
    };
  }, [onClose]);

  let body: ReactNode;
  if (phase === "loading") body = <p className="muted">carregando…</p>;
  else if (phase === "error") body = <p className="file-preview-error">{message}</p>;
  else if (doc.name.toLowerCase().endsWith(".docx")) body = <div className="doc-preview-docx" dangerouslySetInnerHTML={{ __html: html }} />;
  else body = <div className="doc-preview-xlsx" dangerouslySetInnerHTML={{ __html: html }} />;

  return (
    <div className="overlay" role="presentation" onClick={onClose}>
      <div className="file-preview" role="dialog" aria-modal="true"
        aria-label={"Pré-visualização de " + doc.name} onClick={(e) => e.stopPropagation()}>
        <div className="file-preview-head">
          <div className="file-preview-title">
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8zM14 3v5h5" />
            </svg>
            <strong title={doc.name}>{doc.name}</strong>
            <small>{fmtSize(doc.size)}</small>
          </div>
          <div className="file-preview-actions">
            {doc.state === "ready" && (
              <a className="btn" href={api.documentDownloadUrl(doc.id)} download
                aria-label={"baixar " + doc.name}>
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M12 3v12M7 10l5 5 5-5M4 21h16" />
                </svg>
                baixar
              </a>
            )}
            <button type="button" ref={closeRef} className="file-preview-close"
              onClick={onClose} aria-label="fechar pré-visualização">×</button>
          </div>
        </div>
        <div className="file-preview-body">{body}</div>
      </div>
    </div>
  );
}

function fmtSize(n: number): string {
  if (n < 1024) return n + " B";
  if (n < 1024 * 1024) return (n / 1024).toFixed(1).replace(".", ",") + " KB";
  return (n / (1024 * 1024)).toFixed(1).replace(".", ",") + " MB";
}