import type { SupportTicket } from "../types";

/** Um bloco por chamado, com os campos preenchidos; blocos separados por linha em branco. */
export function buildTicketsTxt(tickets: SupportTicket[]): string {
  return tickets.map(ticketBlock).join("\n\n") + "\n";
}

function ticketBlock(t: SupportTicket): string {
  const head = t.code ? `[${t.code}] ${t.title}` : t.title;
  const lines = [
    `=== ${head} ===`,
    `Status: ${t.statusLabel}`,
  ];
  if (t.system) lines.push(`Sistema: ${t.system}`);
  if (t.openedAtBr) lines.push(`Aberto em: ${t.openedAtBr}`);
  lines.push(`Link: ${t.url}`);
  if (t.noteId != null) lines.push(`Nota: ${t.noteTitle || `#${t.noteId}`}`);
  if (t.kanbanCardId != null) lines.push(`Kanban: ${t.kanbanCardTitle || `#${t.kanbanCardId}`}`);
  if (t.notes) lines.push(`Observações: ${t.notes}`);
  return lines.join("\n");
}

/** Baixa o texto como .txt no navegador (mesmo padrão usado no rascunho de nota). */
export function downloadTxt(filename: string, text: string): void {
  const url = URL.createObjectURL(new Blob(["\ufeff" + text], { type: "text/plain;charset=utf-8" }));
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** Nome padrão do arquivo: chamados-AAAA-MM-DD.txt */
export function ticketExportName(todayIso: string): string {
  return `chamados-${todayIso}.txt`;
}