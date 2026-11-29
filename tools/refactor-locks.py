#!/usr/bin/env python3
"""Replace `synchronized (lock) { BODY }` with `return db.transaction(() -> { BODY })`
(or `db.transaction(() -> { BODY })` for void methods).

Used for the HikariCP refactor: per-operation transactions instead of a global lock.
"""
import re
import sys


def find_lock_pattern(text):
    """Find the first `synchronized (lock) {` (optionally with `return` already absent).
    Skips strings, char literals, comments and text blocks."""
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == '"':
            if text.startswith('"""', i):
                end = text.find('"""', i + 3)
                i = n if end < 0 else end + 3
            else:
                i = skip_string(text, i, '"')
            continue
        if ch == "'":
            i = skip_char(text, i)
            continue
        if ch == '/' and text.startswith('//', i):
            end = text.find('\n', i)
            i = n if end < 0 else end + 1
            continue
        if ch == '/' and text.startswith('/*', i):
            end = text.find('*/', i + 2)
            i = n if end < 0 else end + 2
            continue
        if text.startswith('synchronized', i):
            m = re.match(r'synchronized\s*\(\s*lock\s*\)\s*\{', text[i:])
            if m:
                return i, i + m.end()
        i += 1
    return None, None


def skip_string(text, i, quote):
    i += 1
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == '\\':
            i += 2
            continue
        if ch == quote:
            return i + 1
        i += 1
    return n


def skip_char(text, i):
    i += 1
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == '\\':
            i += 2
            continue
        if ch == "'":
            return i + 1
        i += 1
    return n


def find_closing_brace(text, open_idx):
    depth = 0
    i = open_idx
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == '"':
            if text.startswith('"""', i):
                end = text.find('"""', i + 3)
                i = n if end < 0 else end + 3
                continue
            i = skip_string(text, i, '"')
            continue
        if ch == "'":
            i = skip_char(text, i)
            continue
        if ch == '/' and text.startswith('//', i):
            end = text.find('\n', i)
            i = n if end < 0 else end + 1
            continue
        if ch == '/' and text.startswith('/*', i):
            end = text.find('*/', i + 2)
            i = n if end < 0 else end + 2
            continue
        if ch == '{':
            depth += 1
        elif ch == '}':
            depth -= 1
            if depth == 0:
                return i
        i += 1
    raise RuntimeError('unbalanced braces')


def enclosing_return_type(text, pos):
    """Scan backwards from pos for a method declaration; return 'void' or other."""
    lines = text[:pos].splitlines()
    for line in reversed(lines):
        m = re.match(r'^\s*(?:public|private|protected)(?:\s+static)?\s+([\w.<>\[\]?,;?\s]+?)\s+(\w+)\s*\(', line)
        if m:
            ret = m.group(1).strip()
            tokens = ret.split()
            if tokens and tokens[-1].lower() == 'void':
                return 'void'
            return 'value'
    return 'value'


def process_file(path):
    with open(path, encoding='utf-8') as f:
        text = f.read()
    changed = 0
    while True:
        start, brace_end = find_lock_pattern(text)
        if start is None:
            break
        closing = find_closing_brace(text, brace_end - 1)
        body = text[brace_end:closing]
        rt = enclosing_return_type(text, start)
        if rt == 'void':
            replacement = 'db.transaction(() -> {' + body + '});'
        else:
            replacement = 'return db.transaction(() -> {' + body + '});'
        text = text[:start] + replacement + text[closing + 1:]
        changed += 1
    with open(path, 'w', encoding='utf-8') as f:
        f.write(text)
    print(f'{path}: {changed} blocks replaced')


if __name__ == '__main__':
    for p in sys.argv[1:]:
        process_file(p)
