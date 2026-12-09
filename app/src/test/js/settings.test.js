const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

test("settings preserve edited thresholds and send device and feature commands", async () => {
  const html = fs.readFileSync(path.join(__dirname, "../../main/assets/settings.html"), "utf8");
  const script = html.match(/<script>\s*([\s\S]*?)<\/script>/)[1];
  const elements = {};
  function element() {
    return {
      textContent: "", children: [], value: "", hidden: false,
      appendChild(child) { this.children.push(child); },
      replaceChildren() { this.children = []; }
    };
  }
  const document = {
    getElementById: id => elements[id] || (elements[id] = element()),
    createElement: element
  };
  const data = {
    hasSolar: true, hasPropane: true, perfectThreshold: 0.4, acceptableThreshold: 1.5,
    nearbyPermission: true, solarDevice: null, solarScanning: false, solarScanError: null,
    solarDevices: [{ name: "<not markup>", address: "AA:BB" }],
    tanks: [{id: 1, address: null}, {id: 2, address: "EE:FF"}, {id: 3, address: null}],
    propaneScanStatus: "sleeping", propaneScanError: null,
    propaneDevices: ["CC:DD"], network: "Wi-Fi connected",
    address: "http://192.168.1.2:8080", mdnsAddress: "http://camperhub.local:8080",
    discovery: "advertised", imageVersion: 1
  };
  const commands = [];
  const uploads = [];
  const confirmations = [];
  const fetch = async (url, options) => {
    if (url === "/api/settings") return { ok: true, json: async () => data };
    if (url === "/api/camper-image") { uploads.push(options); return { ok: true }; }
    commands.push(JSON.parse(options.body));
    return { ok: true };
  };
  const context = vm.createContext({
    document, fetch, location: { search: "" }, URLSearchParams, setInterval() {},
    confirm: message => { confirmations.push(message); return true; }
  });
  vm.runInContext(script, context);
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(elements.perfect.value, 0.4);
  assert.equal(elements.network.textContent, "Wi-Fi connected");
  assert.equal(elements.address.textContent, "Open on another device: http://192.168.1.2:8080");
  assert.equal(elements.discovery.textContent, "mDNS: http://camperhub.local:8080");
  assert.equal(elements["image-preview"].src, "/Camper.png?v=1");
  data.address = null;
  data.mdnsAddress = null;
  data.discovery = "mDNS unavailable";
  await vm.runInContext("load()", context);
  assert.equal(elements.address.textContent, "Local address unavailable");
  assert.equal(elements.discovery.textContent, "mDNS unavailable");
  assert.equal(elements["solar-devices"].children[0].children[0].textContent, "<not markup> (AA:BB)");
  elements.perfect.value = "0.7";
  await vm.runInContext("load()", context);
  assert.equal(elements.perfect.value, "0.7");
  await elements["has-solar"].onchange({ target: { checked: false } });
  assert.deepEqual(commands[0], { action: "set_solar", enabled: false });
  assert.equal(elements["propane-tanks"].children.length, 3);
  const select = elements["propane-tanks"].children[0].children[0].children[0];
  select.value = "CC:DD";
  await select.onchange();
  assert.deepEqual(commands[1], { action: "assign_tank", tankId: 1, address: "CC:DD" });
  await elements["add-tank"].onclick();
  assert.deepEqual(commands[2], { action: "add_tank" });
  await elements["propane-tanks"].children[1].children[1].onclick();
  assert.deepEqual(commands[3], { action: "remove_tank", tankId: 2 });
  data.tanks = [{id: 1, address: null}, {id: 3, address: null}];
  await vm.runInContext("load()", context);
  assert.deepEqual(elements["propane-tanks"].children.map(row => row.children[0].textContent), ["Tank 1 sensor ", "Tank 2 sensor "]);
  data.tanks = [{id: 1, address: null}, {id: 3, address: null}, {id: 4, address: "EE:FF"}];
  await vm.runInContext("load()", context);
  assert.deepEqual(elements["propane-tanks"].children.map(row => row.children[0].textContent), ["Tank 1 sensor ", "Tank 2 sensor ", "Tank 3 sensor "]);
  data.tanks = [{id: 3, address: null}, {id: 4, address: "EE:FF"}];
  await vm.runInContext("load()", context);
  const rows = elements["propane-tanks"].children;
  assert.deepEqual(rows.map(row => row.children[0].textContent), ["Tank 1 sensor ", "Tank 2 sensor "]);
  assert.equal(rows[1].children[1].textContent, "Remove Tank 2");
  await rows[1].children[1].onclick();
  assert.equal(confirmations[1], "Remove Tank 2 and its sensor assignment?");
  assert.deepEqual(commands[4], { action: "remove_tank", tankId: 4 });
  rows[0].children[0].children[0].value = "CC:DD";
  await rows[0].children[0].children[0].onchange();
  assert.deepEqual(commands[5], { action: "assign_tank", tankId: 3, address: "CC:DD" });
  data.tanks = [];
  await vm.runInContext("load()", context);
  assert.equal(elements["propane-tanks"].children.length, 0);
  const file = { type: "image/jpeg", size: 10 };
  elements["image-file"] = element();
  elements["image-file"].files = [file];
  await elements["image-form"].onsubmit({ preventDefault() {} });
  assert.equal(uploads[0].body, file);
  assert.equal(uploads[0].headers["Content-Type"], "image/jpeg");
  elements["image-file"].files = [{ type: "image/png", size: 8 * 1024 * 1024 + 1 }];
  await elements["image-form"].onsubmit({ preventDefault() {} });
  assert.equal(uploads.length, 1);
  assert.match(elements.message.textContent, /8 MB/);
  await elements["image-reset"].onclick();
  assert.deepEqual(commands[6], { action: "reset_camper_image" });
});
