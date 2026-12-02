import type { ReactNode } from "react";

/**
 * Página de ferramentas locais (ponto-http e ponto-sql).
 *
 * Ambas as páginas são páginas de divulgação de um JAR que roda na máquina do
 * usuário: a mesma casca visual (herói com ícone, grade de recursos, passos,
 * caminhos e flags) e as mesmas cores do app, só o conteúdo muda. Centralizado
 * aqui para as duas nunca divergirem no design.
 */

export type ToolFeature = {
  icon: string;
  title: string;
  desc: string;
};

export type ToolStep = {
  title: string;
  desc?: string;
};

export type ToolPath = {
  label: string;
  value: string;
};

export type ToolFlag = {
  flag: string;
  desc: string;
};

export type ToolPageProps = {
  /** path SVG do ícone grande do herói */
  iconPath: string;
  /** nome curto do produto, ex.: "HTTP" / "SQL" */
  kicker: string;
  title: string;
  tagline: string;
  description: string;
  /** badges do herói (ex.: "Roda local", "Java 17+") */
  badges: string[];
  downloadHref: string;
  localUrl: string;
  localPort: number;
  featuresTitle: string;
  features: ToolFeature[];
  stepsTitle: string;
  steps: ToolStep[];
  pathsTitle: string;
  paths: ToolPath[];
  flagsTitle?: string;
  flags?: ToolFlag[];
  note?: ReactNode;
};

function Ico({ path, className }: { path: string; className?: string }) {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" className={className}>
      <path d={path} />
    </svg>
  );
}

export function ToolPage(props: ToolPageProps) {
  const {
    iconPath, kicker, title, tagline, description, badges,
    downloadHref, localUrl, localPort,
    featuresTitle, features, stepsTitle, steps,
    pathsTitle, paths, flagsTitle, flags, note,
  } = props;

  return (
    <div className="tool-page">
      <section className="tool-hero card">
        <div className="tool-hero-icon" aria-hidden="true">
          <Ico path={iconPath} />
        </div>
        <div className="tool-hero-body">
          <p className="tool-hero-kicker">{kicker}</p>
          <h2 className="tool-hero-title">{title}</h2>
          <p className="tool-hero-tagline">{tagline}</p>
          <p className="muted" style={{ marginTop: 6, lineHeight: 1.6 }}>{description}</p>
          <div className="tool-badges" role="list">
            {badges.map((b) => (
              <span key={b} className="tool-badge" role="listitem">{b}</span>
            ))}
          </div>
        </div>
        <div className="tool-hero-actions">
          <a className="btn primary" href={downloadHref} download="ponto-tools.jar">
            <Ico path="M12 4v12M8 12l4 4 4-4M5 20h14" />
            Baixar ponto-tools.jar
          </a>
          <a className="btn" href={localUrl} target="_blank" rel="noreferrer">
            <Ico path="M14 4H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V9l-5-5zM14 4v5h5" />
            Abrir UI local
          </a>
          <span className="tool-hero-port">porta {localPort}</span>
        </div>
      </section>

      <h2 className="section-title">{featuresTitle}</h2>
      <div className="tool-features">
        {features.map((f) => (
          <div key={f.title} className="tool-feature card">
            <div className="tool-feature-icon" aria-hidden="true">
              <Ico path={f.icon} />
            </div>
            <h3>{f.title}</h3>
            <p className="muted">{f.desc}</p>
          </div>
        ))}
      </div>

      <h2 className="section-title">{stepsTitle}</h2>
      <ol className="tool-steps card">
        {steps.map((s, i) => (
          <li key={s.title} className="tool-step">
            <span className="tool-step-num" aria-hidden="true">{i + 1}</span>
            <div>
              <p className="tool-step-title">{s.title}</p>
              {s.desc && <p className="muted">{s.desc}</p>}
            </div>
          </li>
        ))}
      </ol>

      <div className="tool-grid">
        <div className="card tool-paths">
          <h3>{pathsTitle}</h3>
          {paths.map((p) => (
            <div key={p.label} className="tool-path">
              <span className="tool-path-label">{p.label}</span>
              <code>{p.value}</code>
            </div>
          ))}
        </div>

        {flags && flags.length > 0 && (
          <div className="card tool-flags">
            <h3>{flagsTitle ?? "Flags"}</h3>
            {flags.map((f) => (
              <div key={f.flag} className="tool-flag">
                <code>{f.flag}</code>
                <span className="muted">{f.desc}</span>
              </div>
            ))}
          </div>
        )}
      </div>

      {note && <div className="tool-note card">{note}</div>}
    </div>
  );
}
