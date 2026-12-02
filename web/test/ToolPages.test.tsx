import { describe, it, expect, beforeEach, afterEach } from "vitest";
import { cleanup, render, screen } from "@testing-library/react";
import { HttpClientPage } from "../src/pages/HttpClient";
import { SqlClientPage } from "../src/pages/SqlClient";

/**
 * As duas páginas do cliente local ponto-tools.jar compartilham o mesmo design:
 * mesma casca (.tool-hero), as mesmas cores (variáveis do app) e a mesma ação
 * (Baixar ponto-tools.jar). O conteúdo específico muda: HTTP fala de collection
 * e sync; SQL fala de conexões e keychain.
 */
describe("Páginas do cliente local (HTTP & SQL)", () => {
  beforeEach(cleanup);
  afterEach(cleanup);

  it("HTTP: herói com download, features, passos e flags", () => {
    render(<HttpClientPage />);
    const hero = document.querySelector(".tool-hero");
    expect(hero).toBeTruthy();
    expect(screen.getByText("Ponto Tools · HTTP")).toBeTruthy();
    expect(screen.getAllByText(/Roda na sua máquina/i).length).toBeGreaterThan(0);
    expect(screen.getByText("Baixar ponto-tools.jar").closest("a")?.getAttribute("href")).toBe("/downloads/ponto-tools.jar");
    expect(screen.getAllByText(/collection/i).length).toBeGreaterThan(0);
    expect(screen.getByText("--port=9090")).toBeTruthy();
    expect(screen.getAllByRole("listitem").length).toBeGreaterThanOrEqual(3);
  });

  it("SQL: mesma casca, conteúdo específico de banco", () => {
    render(<SqlClientPage />);
    const hero = document.querySelector(".tool-hero");
    expect(hero).toBeTruthy();
    expect(screen.getByText("Ponto Tools · SQL")).toBeTruthy();
    expect(screen.getByText("Baixar ponto-tools.jar")).toBeTruthy();
    expect(screen.getAllByText(/keychain/i).length).toBeGreaterThan(0);
    expect(screen.getByText("--no-http")).toBeTruthy();
    expect(screen.getByText(/Oracle/)).toBeTruthy();
  });
});
