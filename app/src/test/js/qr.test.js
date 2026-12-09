const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

test("QR page updates when the address changes and hides stale codes", async () => {
  const html = fs.readFileSync(path.join(__dirname, "../../main/assets/qr.html"), "utf8");
  const script = html.match(/<script>\s*([\s\S]*?)<\/script>/)[1];
  const elements = { qr: {}, address: {} };
  let status = { address: "http://192.168.1.10:8080" };
  const context = vm.createContext({
    document: { getElementById: id => elements[id] },
    fetch: async () => ({ ok: true, json: async () => status }),
    setInterval: () => 1,
    console
  });
  vm.runInContext(script, context);
  await vm.runInContext("refresh()", context);
  assert.equal(elements.qr.hidden, false);
  assert.equal(elements.qr.src, "/qr.png?address=" + encodeURIComponent(status.address));
  status = { address: "http://192.168.1.11:8080" };
  await vm.runInContext("refresh()", context);
  assert.equal(elements.address.textContent, status.address);
  assert.equal(elements.qr.src, "/qr.png?address=" + encodeURIComponent(status.address));
  status = { address: null };
  await vm.runInContext("refresh()", context);
  assert.equal(elements.qr.hidden, true);
  assert.match(elements.address.textContent, /unavailable/);
});
