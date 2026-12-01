import { expect, it } from "vitest";
import { tokenizeCode } from "../src/codeTokens";

it("highlights keywords, strings, comments and numbers", () => {
  const tokens = tokenizeCode('if (count > 0) {\n  // nota\n  const x = "texto";\n}', "javascript");
  const kinds = tokens.map((t) => t.kind);
  expect(kinds).toContain("kw");
  expect(kinds).toContain("str");
  expect(kinds).toContain("com");
  expect(kinds).toContain("num");
});

it("handles python hash comments", () => {
  const tokens = tokenizeCode('def f():\n  # comentário\n  return 42', "python");
  const comment = tokens.find((t) => t.kind === "com");
  expect(comment?.text).toContain("#");
});

it("handles block comments", () => {
  const tokens = tokenizeCode('int x = 1; /* bloco */ int y = 2;', "java");
  const comment = tokens.find((t) => t.kind === "com");
  expect(comment?.text).toContain("bloco");
});

it("does not break on empty code", () => {
  expect(tokenizeCode("", "java")).toEqual([]);
});
