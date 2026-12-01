import { render, screen } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { expect, it } from "vitest";
import { NotePreview } from "../src/md";

function renderPreview(body: string) {
  return render(
    <MemoryRouter>
      <NotePreview body={body} onWiki={() => {}} />
    </MemoryRouter>,
  );
}

it("renders markdown links to other notes as note links", () => {
  renderPreview("Veja [Minha outra nota](/notas/42)");
  const link = screen.getByText("Minha outra nota");
  expect(link.closest("a")?.getAttribute("href")).toBe("/notas/42");
});

it("renders wikilinks as buttons", () => {
  renderPreview("Veja [[Minha nota]]");
  expect(screen.getByText("Minha nota")).not.toBeNull();
});

it("renders fenced code blocks with a copy button", () => {
  const { container } = renderPreview("```javascript\nconst x = 1;\n```");
  expect(screen.getByText("Copiar")).not.toBeNull();
  const block = container.querySelector(".code-block-body");
  expect(block?.textContent).toContain("const x = 1;");
});
