import { useCallback, useEffect, useRef, useState, type CSSProperties } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { useCompany } from "../Company";
import { api } from "../api";
import type { DocFile, DocTag } from "../types";
import { classifyDoc } from "./fileKind";
import { FilePreview } from "./FilePreview";
import { DocPreview } from "./DocPreview";

const TAG_COLORS = ["#007aff", "#ff9500", "#34c759", "#af52de", "#ff2d55", "#5ac8fa", "#8e8e93"];

export function DocumentsPage() {
  const { active } = useCompany();
  const [docs, setDocs] = useState<DocFile[]>([]);
  const [tags, setTags] = useState<DocTag[]>([]);
  const [q, setQ] = useState("");
  const [tagFilter, setTagFilter] = useState<number | null>(null);
  const [uploading, setUploading] = useState(false);
  const [error, setError] = useState("");
  const [drop, setDrop] = useState(false);
  const [previewId, setPreviewId] = useState<number | null>(null);
  const [tagEditorId, setTagEditorId] = useState<number | null>(null);
  const [newTag, setNewTag] = useState({ name: "", color: TAG_COLORS[0] });
  const [tagPanel, setTagPanel] = useState(false);
  const fileRef = useRef<HTMLInputElement | null>(null);
  const searchRef = useRef<HTMLInputElement | null>(null);

  const load = useCallback(async (query: string) => {
    try {
      setError("");
      const data = await api.documents({ q: query || undefined, tag: tagFilter ?? undefined });
      setDocs(data.documents);
      setTags(data.tags);
    } catch (e) {
      setError(e instanceof Error ? e.message : "falha ao carregar documentos");
    }
  }, [tagFilter]);

  // Global search lands here as `/documentos?doc=<id>`: open that document's preview
  // and strip the param, so the same document can be reopened by the deep link later.
  const loc = useLocation();
  const nav = useNavigate();
  useEffect(() => {
    const params = new URLSearchParams(loc.search);
    const id = Number(params.get("doc"));
    if (Number.isNaN(id) || !docs.some((d) => d.id === id)) return;
    setPreviewId(id);
    params.delete("doc");
    const qs = params.toString();
    nav({ pathname: loc.pathname, search: qs ? `?${qs}` : "" }, { replace: true });
  }, [loc.search, loc.pathname, docs, nav]);

  // Recarrega quando a empresa troca ou o filtro de tag muda; a busca tem debounce.
  useEffect(() => { void load(q); }, [tagFilter, active?.id]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    const t = setTimeout(() => { void load(q); }, 250);
    return () => clearTimeout(t);
  }, [q]); // eslint-disable-line react-hooks/exhaustive-deps

  const upload = async (files: FileList | File[]) => {
    setUploading(true);
    try {
      for (const f of Array.from(files)) await api.uploadDocument(f);
      await load(q);
    } catch (e) {
      setError(e instanceof Error ? e.message : "falha no upload");
    } finally {
      setUploading(false);
    }
  };

  const rename = async (doc: DocFile) => {
    const name = window.prompt("Novo nome para o documento:", doc.name);
    if (name == null || name.trim() === "" || name === doc.name) return;
    try { await api.renameDocument(doc.id, name.trim()); await load(q); }
    catch (e) { setError(e instanceof Error ? e.message : "falha ao renomear"); }
  };

  const remove = async (doc: DocFile) => {
    if (!window.confirm("Excluir o documento \"" + doc.name + "\"?")) return;
    try {
      await api.removeDocument(doc.id);
      if (previewId === doc.id) setPreviewId(null);
      await load(q);
    } catch (e) { setError(e instanceof Error ? e.message : "falha ao excluir"); }
  };

  const saveTag = async () => {
    if (!newTag.name.trim()) return;
    try { await api.createDocTag({ name: newTag.name.trim(), color: newTag.color }); setNewTag({ name: "", color: TAG_COLORS[0] }); await load(q); }
    catch (e) { setError(e instanceof Error ? e.message : "falha ao criar tag"); }
  };

  const preview = previewId != null ? docs.find((d) => d.id === previewId) ?? null : null;
  const editing = tagEditorId != null ? docs.find((d) => d.id === tagEditorId) ?? null : null;

  return (
    <div className="documents-page">
      <div
        className={("vault-attach documents-drop" + (drop ? " drop" : "")).trim()}
        onDragOver={(e) => { e.preventDefault(); setDrop(true); }}
        onDragLeave={() => setDrop(false)}
        onDrop={(e) => { e.preventDefault(); setDrop(false); if (e.dataTransfer.files?.length) void upload(e.dataTransfer.files); }}
      >
        <input
          ref={fileRef}
          type="file"
          multiple
          hidden
          onChange={(e) => { if (e.target.files?.length) void upload(e.target.files); e.target.value = ""; }}
        />
        <button type="button" className="btn vault-attach-btn" disabled={uploading}
          onClick={() => fileRef.current?.click()} title="enviar documentos">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M12 21V9M7 14l5-5 5 5M4 3h16" />
          </svg>
          {uploading ? "enviando…" : "enviar documentos"}
        </button>
        <input
          ref={searchRef}
          className="documents-search"
          type="search"
          placeholder="buscar por nome…"
          aria-label="buscar documento por nome"
          value={q}
          onChange={(e) => setQ(e.target.value)}
        />
        <button type="button" className={"btn" + (tagPanel ? " sel" : "")}
          onClick={() => setTagPanel(!tagPanel)} aria-expanded={tagPanel}>
          tags
        </button>
      </div>

      {tagPanel && (
        <div className="documents-tagpanel" aria-label="gerenciar tags">
          <div className="documents-newtag">
            <input type="text" placeholder="nova tag" aria-label="nome da nova tag"
              value={newTag.name} maxLength={40}
              onChange={(e) => setNewTag({ ...newTag, name: e.target.value })}
              onKeyDown={(e) => { if (e.key === "Enter") void saveTag(); }} />
            <span className="documents-colors" role="radiogroup" aria-label="cor da tag">
              {TAG_COLORS.map((c) => (
                <button key={c} type="button" role="radio" aria-checked={newTag.color === c}
                  aria-label={"cor " + c} title={c}
                  className={"documents-color" + (newTag.color === c ? " sel" : "")}
                  style={{ background: c }} onClick={() => setNewTag({ ...newTag, color: c })} />
              ))}
            </span>
            <button type="button" className="btn" onClick={() => void saveTag()}>criar</button>
          </div>
          <div className="documents-taglist">
            {tags.length === 0 && <span className="muted">nenhuma tag ainda</span>}
            {tags.map((t) => (
              <span key={t.id} className="vault-chip" style={{ "--tag": t.color } as CSSProperties}>
                {t.name}
                <button type="button" className="vault-chip-x" title={"remover tag " + t.name}
                  onClick={async () => { try { await api.removeDocTag(t.id); await load(q); } catch (e) { setError(e instanceof Error ? e.message : "falha"); } }}>
                  ×
                </button>
              </span>
            ))}
          </div>
        </div>
      )}

      {tags.length > 0 && (
        <div className="documents-chips" role="tablist" aria-label="filtrar por tag">
          <button type="button" role="tab" aria-selected={tagFilter == null}
            className={"chip" + (tagFilter == null ? " sel" : "")}
            onClick={() => setTagFilter(null)}>todos</button>
          {tags.map((t) => (
            <button key={t.id} type="button" role="tab" aria-selected={tagFilter === t.id}
              className={"chip" + (tagFilter === t.id ? " sel" : "")}
              onClick={() => setTagFilter(tagFilter === t.id ? null : t.id)}>
              {t.name}
            </button>
          ))}
        </div>
      )}

      {error && <p className="file-preview-error" role="alert">{error}</p>}

      {docs.length === 0 && !uploading && (
        <p className="muted">{q || tagFilter ? "Nenhum documento encontrado." : "Arraste arquivos aqui ou use “enviar documentos”. PDFs, Word, Excel, imagens e textos."}</p>
      )}

      <div className="documents-list">
        {docs.map((d) => {
          const kind = classifyDoc(d.name, d.ctype);
          return (
            <div key={d.id} className="documents-row">
              <button type="button" className="documents-name" title={"visualizar " + d.name}
                onClick={() => setPreviewId(d.id)}>
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8zM14 3v5h5" />
                </svg>
                <span>{d.name}</span>
                <small className="documents-kind">{kindLabel(kind)}</small>
              </button>
              <span className="documents-meta">
                <small>{fmtSize(d.size)}</small>
                <small>{d.crea}</small>
                {d.state !== "ready" && <small> · {d.state === "uploading" ? "envio pendente" : "falhou"}</small>}
              </span>
              <span className="documents-rowtags">
                {d.tags.map((t) => (
                  <span key={t.id} className="vault-chip" style={{ "--tag": t.color } as CSSProperties}>{t.name}</span>
                ))}
              </span>
              <span className="documents-actions">
                <button type="button" className="btn" title="editar tags" onClick={() => setTagEditorId(tagEditorId === d.id ? null : d.id)}>tags</button>
                <button type="button" className="btn" title="renomear" onClick={() => void rename(d)}>renomear</button>
                <a className="btn" href={api.documentDownloadUrl(d.id)} download title={"baixar " + d.name}>baixar</a>
                <button type="button" className="btn documents-danger" title="excluir" onClick={() => void remove(d)}>excluir</button>
              </span>
            </div>
          );
        })}
      </div>

      {editing && (
        <TagEditor doc={editing} tags={tags}
          onClose={() => setTagEditorId(null)}
          onSaved={async () => { await load(q); setTagEditorId(null); }} />
      )}

      {preview && (
        classifyDoc(preview.name, preview.ctype) === "docx" || classifyDoc(preview.name, preview.ctype) === "xlsx" ? (
          <DocPreview doc={preview} onClose={() => setPreviewId(null)} />
        ) : (
          <FilePreview
            file={preview}
            downloadUrl={api.documentDownloadUrl(preview.id)}
            loadBytes={() => api.documentBytes(preview.id)}
            onClose={() => setPreviewId(null)}
          />
        )
      )}
    </div>
  );
}

function TagEditor({ doc, tags, onClose, onSaved }: {
  doc: DocFile; tags: DocTag[]; onClose: () => void; onSaved: () => Promise<void>;
}) {
  const [sel, setSel] = useState<Set<number>>(new Set(doc.tags.map((t) => t.id)));
  const [busy, setBusy] = useState(false);
  return (
    <div className="overlay" role="presentation" onClick={onClose}>
      <div className="file-preview documents-tageditor" role="dialog" aria-modal="true"
        aria-label={"tags de " + doc.name} onClick={(e) => e.stopPropagation()}>
        <div className="file-preview-head">
          <div className="file-preview-title"><strong>tags de {doc.name}</strong></div>
          <button type="button" className="file-preview-close" onClick={onClose} aria-label="fechar">×</button>
        </div>
        <div className="documents-tageditor-body">
          {tags.length === 0 && <p className="muted">Crie tags no botão “tags” acima.</p>}
          {tags.map((t) => (
            <label key={t.id} className="documents-tagcheck">
              <input type="checkbox" checked={sel.has(t.id)}
                onChange={(e) => {
                  const next = new Set(sel);
                  if (e.target.checked) next.add(t.id); else next.delete(t.id);
                  setSel(next);
                }} />
              <span className="vault-chip" style={{ "--tag": t.color } as CSSProperties}>{t.name}</span>
            </label>
          ))}
          <button type="button" className="btn" disabled={busy}
            onClick={async () => {
              setBusy(true);
              try { await api.setDocTags(doc.id, Array.from(sel)); await onSaved(); }
              finally { setBusy(false); }
            }}>
            {busy ? "salvando…" : "salvar"}
          </button>
        </div>
      </div>
    </div>
  );
}

function kindLabel(kind: string): string {
  switch (kind) {
    case "image": return "imagem";
    case "pdf": return "PDF";
    case "text": return "texto";
    case "docx": return "Word";
    case "xlsx": return "Excel";
    default: return "arquivo";
  }
}

function fmtSize(n: number): string {
  if (n < 1024) return n + " B";
  if (n < 1024 * 1024) return (n / 1024).toFixed(1).replace(".", ",") + " KB";
  return (n / (1024 * 1024)).toFixed(1).replace(".", ",") + " MB";
}