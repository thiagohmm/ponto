import { useNavigate } from "react-router-dom";
import type { NoteLink, NoteRevision, NoteTemplate } from "../types";

/** Collapsible panel listing a note's revisions with a simple diff. */
export function RevisionsPanel({
  revisions, loading, currentTitle, detail, onDetail, onRestore, diffFor, describe,
}: {
  revisions: NoteRevision[];
  loading: boolean;
  currentTitle: string;
  detail: NoteRevision | null;
  onDetail: (rev: NoteRevision | null) => void;
  onRestore: (rev: NoteRevision) => void;
  diffFor: (rev: NoteRevision) => { op: "same" | "add" | "del"; text: string }[];
  describe: (rev: NoteRevision) => string;
}) {
  if (loading) return <div className="vault-panel"><p className="muted">Carregando histórico…</p></div>;
  return (
    <div className="vault-panel">
      <h3 className="vault-panel-title">Histórico de revisões</h3>
      {revisions.length === 0 ? (
        <p className="muted">Nenhuma revisão anterior. O conteúdo atual será registrado ao salvar.</p>
      ) : (
        <ul className="vault-revisions">
          {revisions.map((rev) => (
            <li key={rev.id} className={detail?.id === rev.id ? "on" : ""}>
              <button
                type="button"
                className="vault-revision-row"
                onClick={() => onDetail(detail?.id === rev.id ? null : rev)}
              >
                <span className="vault-revision-title">{rev.title || "(sem título)"}</span>
                <span className="vault-revision-meta">{rev.created} · {describe(rev)}</span>
              </button>
              {detail?.id === rev.id && (
                <div className="vault-revision-diff">
                  <p className="vault-revision-note">
                    Comparando a revisão ({rev.created}) com o conteúdo atual ({currentTitle || "(sem título)"})
                  </p>
                  <pre>{diffFor(rev).map((d, i) => (
                    <span key={i} className={"diff-" + d.op}>
                      {d.op === "add" ? "+ " : d.op === "del" ? "− " : "  "}{d.text}{"\n"}
                    </span>
                  ))}</pre>
                  <button type="button" className="btn" onClick={() => onRestore(rev)}>Restaurar esta revisão</button>
                </div>
              )}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/** Template picker + manager. */
export function TemplatesPanel({
  templates, loading, manage, setManage, newName, newBody, onNewName, onNewBody, onSaveNew, onApply, onRename, onRemove,
}: {
  templates: NoteTemplate[];
  loading: boolean;
  manage: boolean;
  setManage: (v: boolean) => void;
  newName: string;
  newBody: string;
  onNewName: (v: string) => void;
  onNewBody: (v: string) => void;
  onSaveNew: () => void;
  onApply: (t: NoteTemplate) => void;
  onRename: (t: NoteTemplate) => void;
  onRemove: (t: NoteTemplate) => void;
}) {
  if (loading) return <div className="vault-panel"><p className="muted">Carregando templates…</p></div>;
  return (
    <div className="vault-panel">
      <div className="vault-panel-head">
        <h3 className="vault-panel-title">Templates</h3>
        <button type="button" className="vault-chip ghost" onClick={() => setManage(!manage)}>
          {manage ? "Concluir" : "Gerenciar"}
        </button>
      </div>
      {templates.length === 0 ? (
        <p className="muted">Nenhum template ainda. Crie um para preencher notas rapidamente.</p>
      ) : (
        <ul className="vault-templates">
          {templates.map((t) => (
            <li key={t.id}>
              {manage ? (
                <div className="vault-template-row">
                  <div className="vault-template-info">
                    <strong>{t.name}</strong>
                    <small>{t.created}</small>
                  </div>
                  <div className="vault-template-actions">
                    <button type="button" className="vault-chip ghost" onClick={() => onRename(t)}>Renomear</button>
                    <button type="button" className="vault-chip ghost" onClick={() => onRemove(t)}>Apagar</button>
                  </div>
                </div>
              ) : (
                <button type="button" className="vault-template-apply" onClick={() => onApply(t)}>
                  <span className="vault-template-name">{t.name}</span>
                  <span className="vault-template-excerpt">{t.body.split("\n").find((l) => l.trim()) ?? ""}</span>
                </button>
              )}
            </li>
          ))}
        </ul>
      )}
      {manage && (
        <div className="vault-template-new">
          <input
            className="vault-search-input"
            placeholder="Nome do template"
            value={newName}
            onChange={(e) => onNewName(e.target.value)}
          />
          <textarea
            className="vault-template-body"
            placeholder="Conteúdo do template (markdown)"
            value={newBody}
            onChange={(e) => onNewBody(e.target.value)}
            rows={4}
          />
          <button type="button" className="btn primary" disabled={!newName.trim()} onClick={onSaveNew}>
            Criar template
          </button>
        </div>
      )}
    </div>
  );
}

/** Links and backlinks for the current note. */
export function NoteLinksPanel({
  links, backlinks, loading, onOpen, noteId,
}: {
  links: NoteLink[];
  backlinks: NoteLink[];
  loading: boolean;
  onOpen: (id: number) => void;
  noteId?: number;
}) {
  const nav = useNavigate();
  if (loading) return <div className="vault-panel"><p className="muted">Carregando links…</p></div>;
  return (
    <div className="vault-panel">
      <h3 className="vault-panel-title">Ligações</h3>
      {links.length === 0 ? (
        <p className="muted">Esta nota não liga para outras notas. Use [[titulo]] ou [texto](/notas/id).</p>
      ) : (
        <ul className="vault-links">
          {links.map((l) => (
            <li key={l.id}>
              <button type="button" className="vault-link-row" onClick={() => onOpen(l.id)}>
                <span className="vault-link-title">{l.title}</span>
                <span className="vault-link-kind">{l.kind === "wikilink" ? "wikilink" : "link markdown"}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
      <h3 className="vault-panel-title">Ligadas de</h3>
      {backlinks.length === 0 ? (
        <p className="muted">Nenhuma nota aponta para esta.</p>
      ) : (
        <ul className="vault-links">
          {backlinks.map((b) => (
            <li key={b.id}>
              <button type="button" className="vault-link-row" onClick={() => onOpen(b.id)}>
                <span className="vault-link-title">{b.title}</span>
                <span className="vault-link-kind">{b.kind === "wikilink" ? "wikilink" : "link markdown"}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
      {noteId ? (
        <button type="button" className="btn grafo-link-btn" onClick={() => nav(`/grafo?focus=note:${noteId}`)}>
          Ver no grafo
        </button>
      ) : null}
    </div>
  );
}
