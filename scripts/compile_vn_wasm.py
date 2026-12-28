#!/usr/bin/env python3
"""
Homomorphic ViNext (.vn) -> WebAssembly 1.0 (0-libc, 0-import, < 2 KB) Compiler
for ViNext Tactile v2.2.0.

Parses Vietnamese ViNext DSL files (vinext_dsl/*.vn), validates @require/@ensure
contract headers, emits a strictly self-contained WebAssembly 1.0 binary module
matching the 0-libc convention of BachDaThan/ViNext targets/emit_backends.c,
and optionally wraps/signs a 48-byte VNM1 capsule via pq_sign_tool.
"""

from __future__ import annotations

import argparse
import hashlib
import os
import re
import struct
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional, Tuple

I32 = 0x7F
F32 = 0x7D
VOID = 0x40


# ---------------- LEB128 & Wasm Binary Helpers ----------------

def uleb128(n: int) -> bytes:
    assert n >= 0
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def sleb128(n: int) -> bytes:
    out = bytearray()
    more = True
    while more:
        b = n & 0x7F
        n >>= 7
        if (n == 0 and (b & 0x40) == 0) or (n == -1 and (b & 0x40) != 0):
            more = False
        else:
            b |= 0x80
        out.append(b)
    return bytes(out)


def wasm_vec(items: List[bytes]) -> bytes:
    return uleb128(len(items)) + b"".join(items)


def wasm_sec(sec_id: int, body: bytes) -> bytes:
    return bytes([sec_id]) + uleb128(len(body)) + body


def wasm_str(s: str) -> bytes:
    b = s.encode("utf-8")
    return uleb128(len(b)) + b


# ---------------- Vietnamese .vn Lexer & Parser ----------------

TOKEN_RE = re.compile(
    r"""
    (?P<WS>\s+)
    |(?P<COMMENT>//[^\n]*)
    |(?P<FLOAT>\d+\.\d+)
    |(?P<INT>\d+)
    |(?P<OP>->|<=|>=|==|!=|&&|\|\||[+\-*/<>=(){},;:])
    |(?P<IDENT>[^\W\d][\w]*)
    """,
    re.VERBOSE | re.UNICODE,
)


@dataclass
class Token:
    kind: str
    value: str
    line: int


@dataclass
class FnDef:
    name: str
    params: List[Tuple[str, int]]
    ret_type: int
    body: list


def tokenize(source: str) -> List[Token]:
    tokens: List[Token] = []
    line = 1
    pos = 0
    while pos < len(source):
        m = TOKEN_RE.match(source, pos)
        if not m:
            raise SyntaxError(f"Line {line}: unexpected char {source[pos]!r}")
        kind = m.lastgroup
        text = m.group()
        if kind == "WS":
            line += text.count("\n")
        elif kind == "COMMENT":
            pass
        else:
            tokens.append(Token(kind, text, line))
        pos = m.end()
    return tokens


def extract_contracts(source: str) -> Tuple[List[str], List[str]]:
    reqs = re.findall(r"//\s*@require\s+(.+)", source)
    enss = re.findall(r"//\s*@ensure\s+(.+)", source)
    return reqs, enss


class Parser:
    def __init__(self, tokens: List[Token]):
        self.tokens = tokens
        self.i = 0

    def peek(self, off: int = 0) -> Optional[Token]:
        idx = self.i + off
        return self.tokens[idx] if 0 <= idx < len(self.tokens) else None

    def eat(self, expected: Optional[str] = None) -> Token:
        t = self.peek()
        if t is None:
            raise SyntaxError(f"Unexpected EOF (expected {expected})")
        if expected is not None and t.value != expected:
            raise SyntaxError(f"Line {t.line}: expected {expected!r}, got {t.value!r}")
        self.i += 1
        return t

    def parse_type(self) -> int:
        t = self.eat()
        if t.value == "i32":
            return I32
        if t.value == "f32":
            return F32
        raise SyntaxError(f"Line {t.line}: unsupported type {t.value!r}")

    def parse_program(self) -> List[FnDef]:
        fns: List[FnDef] = []
        while self.peek() is not None:
            fns.append(self.parse_fn())
        return fns

    def parse_fn(self) -> FnDef:
        self.eat("hàm")
        name = self.eat().value
        self.eat("(")
        params: List[Tuple[str, int]] = []
        if self.peek() and self.peek().value != ")":
            while True:
                pname = self.eat().value
                self.eat(":")
                ptype = self.parse_type()
                params.append((pname, ptype))
                if self.peek() and self.peek().value == ",":
                    self.eat(",")
                    continue
                break
        self.eat(")")
        self.eat("->")
        ret_type = self.parse_type()
        body = self.parse_block()
        return FnDef(name, params, ret_type, body)

    def parse_block(self) -> list:
        self.eat("{")
        stmts = []
        while self.peek() and self.peek().value != "}":
            stmts.append(self.parse_stmt())
        self.eat("}")
        return stmts

    def parse_stmt(self):
        t = self.peek()
        assert t is not None
        if t.value == "biến":
            self.eat("biến")
            name = self.eat().value
            self.eat("=")
            expr = self.parse_expr()
            self.eat(";")
            return ("let", name, expr)
        if t.value == "nếu":
            self.eat("nếu")
            self.eat("(")
            cond = self.parse_expr()
            self.eat(")")
            then_b = self.parse_block()
            else_b = None
            if self.peek() and self.peek().value == "ngược_lại":
                self.eat("ngược_lại")
                else_b = self.parse_block()
            return ("if", cond, then_b, else_b)
        if t.value == "trả_về":
            self.eat("trả_về")
            expr = self.parse_expr()
            self.eat(";")
            return ("ret", expr)
        if t.kind == "IDENT" and self.peek(1) and self.peek(1).value == "=":
            name = self.eat().value
            self.eat("=")
            expr = self.parse_expr()
            self.eat(";")
            return ("assign", name, expr)
        raise SyntaxError(f"Line {t.line}: unsupported statement starting with {t.value!r}")

    def parse_expr(self):
        return self.parse_cmp()

    def parse_cmp(self):
        left = self.parse_add()
        while self.peek() and self.peek().value in ("<", "<=", ">", ">=", "==", "!="):
            op = self.eat().value
            right = self.parse_add()
            left = ("bin", op, left, right)
        return left

    def parse_add(self):
        left = self.parse_mul()
        while self.peek() and self.peek().value in ("+", "-"):
            op = self.eat().value
            right = self.parse_mul()
            left = ("bin", op, left, right)
        return left

    def parse_mul(self):
        left = self.parse_primary()
        while self.peek() and self.peek().value in ("*", "/"):
            op = self.eat().value
            right = self.parse_primary()
            left = ("bin", op, left, right)
        return left

    def parse_primary(self):
        t = self.peek()
        if t is None:
            raise SyntaxError("Unexpected EOF in expression")
        if t.value == "(":
            self.eat("(")
            e = self.parse_expr()
            self.eat(")")
            return e
        if t.value == "-":
            self.eat("-")
            e = self.parse_primary()
            return ("neg", e)
        if t.kind == "FLOAT":
            self.eat()
            return ("f32", float(t.value))
        if t.kind == "INT":
            self.eat()
            return ("i32", int(t.value))
        if t.kind == "IDENT":
            self.eat()
            return ("var", t.value)
        raise SyntaxError(f"Line {t.line}: unexpected token {t.value!r} in expression")


# ---------------- AST -> WebAssembly 1.0 Bytecode Compiler ----------------

def infer_type(expr, env: Dict[str, int]) -> int:
    k = expr[0]
    if k == "i32":
        return I32
    if k == "f32":
        return F32
    if k == "var":
        return env[expr[1]]
    if k == "neg":
        return infer_type(expr[1], env)
    if k == "bin":
        op = expr[1]
        if op in ("<", "<=", ">", ">=", "==", "!="):
            return I32
        lt = infer_type(expr[2], env)
        rt = infer_type(expr[3], env)
        return F32 if (lt == F32 or rt == F32) else I32
    raise ValueError(f"Unknown expr: {expr}")


def emit_expr(expr, env: Dict[str, int], idx_map: Dict[str, int], out: bytearray) -> int:
    k = expr[0]
    if k == "i32":
        out.append(0x41)
        out.extend(sleb128(expr[1]))
        return I32
    if k == "f32":
        out.append(0x43)
        out.extend(struct.pack("<f", expr[1]))
        return F32
    if k == "var":
        name = expr[1]
        out.append(0x20)
        out.extend(uleb128(idx_map[name]))
        return env[name]
    if k == "neg":
        t = emit_expr(expr[1], env, idx_map, out)
        if t == F32:
            out.append(0x8C)  # f32.neg
            return F32
        # 0 - x for i32
        tmp = bytearray()
        tmp.append(0x41)
        tmp.extend(sleb128(0))
        emit_expr(expr[1], env, idx_map, tmp)
        tmp.append(0x6B)
        raise ValueError("Use explicit 0 - x for i32 negation")
    if k == "bin":
        op = expr[1]
        lt = infer_type(expr[2], env)
        rt = infer_type(expr[3], env)
        use_f32 = (lt == F32 or rt == F32)
        emit_expr(expr[2], env, idx_map, out)
        if use_f32 and lt == I32:
            out.append(0xB2)  # f32.convert_i32_s
        emit_expr(expr[3], env, idx_map, out)
        if use_f32 and rt == I32:
            out.append(0xB2)

        if use_f32:
            f32_ops = {
                "+": 0x92, "-": 0x93, "*": 0x94, "/": 0x95,
                "==": 0x5B, "!=": 0x5C, "<": 0x5D, ">": 0x5E, "<=": 0x5F, ">=": 0x60,
            }
            out.append(f32_ops[op])
        else:
            i32_ops = {
                "+": 0x6A, "-": 0x6B, "*": 0x6C, "/": 0x6D,
                "==": 0x46, "!=": 0x47, "<": 0x48, ">": 0x4A, "<=": 0x4C, ">=": 0x4E,
            }
            out.append(i32_ops[op])
        return I32 if op in ("<", "<=", ">", ">=", "==", "!=") else (F32 if use_f32 else I32)
    raise ValueError(f"Unsupported expr: {expr}")


def collect_locals(stmts: list, env: Dict[str, int], extra_locals: List[Tuple[str, int]]) -> None:
    for st in stmts:
        if st[0] == "let":
            name, expr = st[1], st[2]
            t = infer_type(expr, env)
            if name not in env:
                env[name] = t
                extra_locals.append((name, t))
        elif st[0] == "if":
            collect_locals(st[2], env, extra_locals)
            if st[3]:
                collect_locals(st[3], env, extra_locals)


def emit_stmts(stmts: list, env: Dict[str, int], idx_map: Dict[str, int], ret_type: int, out: bytearray) -> None:
    for st in stmts:
        kind = st[0]
        if kind in ("let", "assign"):
            name, expr = st[1], st[2]
            et = emit_expr(expr, env, idx_map, out)
            if env[name] == F32 and et == I32:
                out.append(0xB2)
            out.append(0x21)  # local.set
            out.extend(uleb128(idx_map[name]))
        elif kind == "if":
            emit_expr(st[1], env, idx_map, out)
            out.append(0x04)  # if void
            out.append(VOID)
            emit_stmts(st[2], env, idx_map, ret_type, out)
            if st[3]:
                out.append(0x05)  # else
                emit_stmts(st[3], env, idx_map, ret_type, out)
            out.append(0x0B)  # end
        elif kind == "ret":
            et = emit_expr(st[1], env, idx_map, out)
            if ret_type == F32 and et == I32:
                out.append(0xB2)
            out.append(0x0F)  # return


def compile_functions_to_wasm(fns: List[FnDef]) -> bytes:
    type_items: List[bytes] = []
    func_items: List[bytes] = []
    export_items: List[bytes] = []
    code_items: List[bytes] = []

    for fi, fn in enumerate(fns):
        # Type entry: 0x60 params results
        params_b = wasm_vec([bytes([pt]) for _, pt in fn.params])
        rets_b = wasm_vec([bytes([fn.ret_type])])
        type_items.append(b"\x60" + params_b + rets_b)
        func_items.append(uleb128(fi))
        export_items.append(wasm_str(fn.name) + bytes([0x00]) + uleb128(fi))

        env: Dict[str, int] = {name: pt for name, pt in fn.params}
        idx_map: Dict[str, int] = {name: i for i, (name, _) in enumerate(fn.params)}
        extra_locals: List[Tuple[str, int]] = []
        collect_locals(fn.body, env, extra_locals)
        for offset, (lname, _) in enumerate(extra_locals):
            idx_map[lname] = len(fn.params) + offset

        local_decls = [uleb128(1) + bytes([lt]) for _, lt in extra_locals]
        body = bytearray()
        emit_stmts(fn.body, env, idx_map, fn.ret_type, body)
        # Fallback return default value if flow reaches end
        if fn.ret_type == F32:
            body.append(0x43)
            body.extend(struct.pack("<f", 0.0))
        else:
            body.append(0x41)
            body.extend(sleb128(0))
        body.append(0x0B)  # function end

        func_body = wasm_vec(local_decls) + bytes(body)
        code_items.append(uleb128(len(func_body)) + func_body)

    wasm = bytearray(b"\x00asm\x01\x00\x00\x00")
    wasm.extend(wasm_sec(1, wasm_vec(type_items)))
    wasm.extend(wasm_sec(3, wasm_vec(func_items)))
    wasm.extend(wasm_sec(7, wasm_vec(export_items)))
    wasm.extend(wasm_sec(10, wasm_vec(code_items)))
    return bytes(wasm)


def emit_infinite_loop_wasm() -> bytes:
    """Emit a valid WebAssembly 1.0 module with an infinite loop for BS-8 fuel-guard testing."""
    t_sec = wasm_sec(1, wasm_vec([b"\x60" + wasm_vec([]) + wasm_vec([bytes([I32])])]))
    f_sec = wasm_sec(3, wasm_vec([uleb128(0)]))
    e_sec = wasm_sec(7, wasm_vec([wasm_str("spin") + b"\x00" + uleb128(0)]))
    # (loop $L (br $L)) (i32.const 1)
    body = bytes([0x03, VOID, 0x0C, 0x00, 0x0B, 0x41, 0x01, 0x0B])
    func_body = wasm_vec([]) + body
    c_sec = wasm_sec(10, wasm_vec([uleb128(len(func_body)) + func_body]))
    return b"\x00asm\x01\x00\x00\x00" + t_sec + f_sec + e_sec + c_sec


def wrap_vnm1_with_pq(wasm_bytes: bytes, pq_tool: Path, seed_hex: str, rules_version: int, out_vnm1: Path, out_pub: Path) -> None:
    """
    Create a VNM1-framed post-quantum signed capsule:
      [0..4)   magic = "VNM1"
      [4..6)   format_ver = 1 (LE u16)
      [6..8)   flags = 0 (LE u16)
      [8..12)  rules_version (LE u32)
      [12..16) wasm_len (LE u32)
      [16..48) SHA3-256 display tag (actual cryptographic auth is VNVC SHA3-256 + SLH-DSA!)
      [48..48+wasm_len) raw WebAssembly 1.0 bytes
      [48+wasm_len..)   VNVC 48B + proof + SLH-DSA-SHAKE-128f (17,088 B) certificate over raw wasm
    """
    wasm_sha = hashlib.sha3_256(wasm_bytes).digest()
    header = struct.pack("<4sHHII32s", b"VNM1", 1, 0, rules_version, len(wasm_bytes), wasm_sha)
    with tempfile.TemporaryDirectory() as td:
        td_path = Path(td)
        raw_wasm = td_path / "rules.wasm"
        proof = td_path / "proof.txt"
        vnvc = td_path / "rules.vnvc"
        raw_wasm.write_bytes(wasm_bytes)
        proof.write_text(f"ViNext-Tactile VNM1 rules_version={rules_version} len={len(wasm_bytes)}\n", encoding="utf-8")
        subprocess.run(
            [str(pq_tool), "sign", seed_hex, str(raw_wasm), str(proof), str(vnvc), str(out_pub)],
            check=True,
        )
        cert_bytes = vnvc.read_bytes()
    out_vnm1.parent.mkdir(parents=True, exist_ok=True)
    out_vnm1.write_bytes(header + wasm_bytes + cert_bytes)


def main() -> int:
    ap = argparse.ArgumentParser(description="Compile ViNext (.vn) DSL rules into WebAssembly 1.0 (0-libc)")
    ap.add_argument("--input", nargs="*", default=["vinext_dsl/bo_loc_cam_ung.vn", "vinext_dsl/luat_xa_tu.vn"])
    ap.add_argument("--out", default="native/bin/tactile_rules.wasm")
    ap.add_argument("--emit-infinite-loop", default="", help="Emit malicious infinite-loop wasm for BS-8 testing")
    ap.add_argument("--sign-vnm1", default="", help="Optional output path for PQ-signed .vnm1 capsule")
    ap.add_argument("--out-pub", default="", help="Optional output path for SLH-DSA public key hex")
    ap.add_argument("--pq-tool", default="native/bin/pq_sign_tool")
    ap.add_argument("--seed-hex", default="")
    ap.add_argument("--rules-version", type=int, default=220)
    args = ap.parse_args()

    if args.emit_infinite_loop:
        p = Path(args.emit_infinite_loop)
        p.parent.mkdir(parents=True, exist_ok=True)
        b = emit_infinite_loop_wasm()
        p.write_bytes(b)
        print(f"[wasm] emitted infinite-loop test module: {p} ({len(b)} B)")
        return 0

    all_fns: List[FnDef] = []
    contract_count = 0
    for inp in args.input:
        src = Path(inp).read_text(encoding="utf-8")
        reqs, enss = extract_contracts(src)
        if not reqs or not enss:
            raise RuntimeError(f"{inp}: missing @require/@ensure contract annotations")
        contract_count += len(reqs) + len(enss)
        toks = tokenize(src)
        fns = Parser(toks).parse_program()
        all_fns.extend(fns)

    version_fn = next((fn for fn in all_fns if fn.name == "phien_ban"), None)
    if version_fn is None or version_fn.body != [("ret", ("i32", args.rules_version))]:
        raise ValueError("phien_ban() must match --rules-version")
    wasm_bytes = compile_functions_to_wasm(all_fns)
    if len(wasm_bytes) >= 2048:
        raise RuntimeError(f"Generated wasm exceeds 2 KB budget: {len(wasm_bytes)} B")

    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(wasm_bytes)
    print(f"[vn->wasm] compiled {len(args.input)} .vn files ({len(all_fns)} exports, {contract_count} contracts) -> {out_path} ({len(wasm_bytes)} B, 0 imports)")

    if args.sign_vnm1:
        seed_hex = args.seed_hex.strip()
        if not seed_hex:
            seed_hex = os.urandom(48).hex()
        pub_path = Path(args.out_pub) if args.out_pub else Path(args.sign_vnm1).with_suffix(".pub")
        wrap_vnm1_with_pq(wasm_bytes, Path(args.pq_tool), seed_hex, args.rules_version, Path(args.sign_vnm1), pub_path)
        print(f"[vnm1] signed PQ capsule -> {args.sign_vnm1} ({Path(args.sign_vnm1).stat().st_size} B)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
