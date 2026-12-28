#!/usr/bin/env node
// Independent WebAssembly 1.0 runtime: do not rely solely on the project's VM.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const path = process.argv[2] ?? 'native/bin/tactile_rules.wasm';
const module = new WebAssembly.Module(readFileSync(path));
assert.equal(WebAssembly.Module.imports(module).length, 0, '0-libc rules must have zero imports');
const { tinh_nguong_loc: filter, co_nen_xa_tu: discharge, phien_ban: version } = new WebAssembly.Instance(module).exports;
assert.equal(version(), 220);
const f = Math.fround;
let checks = 2;
for (let points = 1; points <= 20; points++) {
  for (const temp of [0, 25, 35.79, 35.8, 36.19, 36.2, 36.4, 37, 38.49, 38.5, 85].map(f)) {
    const preheat = f(points <= 5 ? 35.8 : 37);
    const engage = f(points <= 5 ? 36.2 : 38.5);
    for (const speed of [0, 0.5, 1.8, 50].map(f)) {
      let expected = points <= 5 ? 1.22 : 0.88;
      if (temp >= engage) expected += points <= 5 ? 0.42 : 0.30;
      else if (temp >= preheat) expected += points <= 5 ? 0.24 : 0.12;
      if (speed >= f(1.8)) expected -= 0.14;
      const actual = filter(temp, speed, points);
      assert.ok(Math.abs(actual - expected) < 0.00001, `${temp}C ${points}pt: ${actual} != ${expected}`);
      assert.ok(actual >= 0.65 && actual <= 2.25);
      checks += 2;
    }
    for (const noise of [0, 0.45, 0.72, 0.88, 10].map(f)) {
      for (const pickup of [0, 1]) {
        const expected = pickup || temp >= engage || (temp >= preheat ? noise >= f(0.72) : noise >= f(0.88));
        assert.equal(discharge(noise, temp, pickup, points), expected ? 1 : 0);
        checks++;
      }
    }
  }
}
console.log(`[wasm-node] ver=220 0 imports checks=${checks} hard_failures=0 skipped=0`);
