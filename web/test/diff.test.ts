import { expect, it } from "vitest";
import { describeChange, diffLines } from "../src/diff";

it("identifies added and removed lines", () => {
  const ops = diffLines("a\nb\nc", "a\nb\nd");
  const del = ops.filter((o) => o.op === "del").map((o) => o.text);
  const add = ops.filter((o) => o.op === "add").map((o) => o.text);
  expect(del).toContain("c");
  expect(add).toContain("d");
});

it("reports unchanged when there is no difference", () => {
  expect(describeChange("a\nb", "a\nb")).toBe("sem alterações");
});

it("summarizes additions and removals", () => {
  expect(describeChange("a\nb", "a\nb\nc\nd")).toBe("+2 linhas");
});
