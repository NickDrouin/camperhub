const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const { camperOverlay } = require("../../main/assets/overlay.js");

function element() {
  return {
    textContent: "", children: [], style: {}, dataset: {}, attributes: {},
    addEventListener() {},
    setAttribute(name, value) { this.attributes[name] = value; },
    appendChild(child) { this.children.push(child); },
    replaceChildren() { this.children = []; }
  };
}

test("marks the extreme corners for all pitch and roll sign combinations", () => {
  const cases = [
    [1, 1, "front-left", "rear-right"],
    [1, -1, "front-right", "rear-left"],
    [-1, 1, "rear-left", "front-right"],
    [-1, -1, "rear-right", "front-left"]
  ];
  for (const [pitch, roll, high, low] of cases) {
    const corners = camperOverlay(pitch, roll, 0.2);
    assert.equal(corners[high], "high");
    assert.equal(corners[low], "low");
    assert.equal(Object.values(corners).filter(value => value === "neutral").length, 2);
  }
});

test("a single active axis highlights both corners on each end", () => {
  assert.deepEqual(camperOverlay(0.5, 0.2, 0.2), {
    "front-left": "high", "front-right": "high", "rear-left": "low", "rear-right": "low"
  });
  assert.deepEqual(camperOverlay(0, 0.5, 0.2), {
    "front-left": "high", "front-right": "low", "rear-left": "high", "rear-right": "low"
  });
});

test("threshold boundaries are neutral and invalid readings have no overlay", () => {
  assert.ok(Object.values(camperOverlay(-0.2, 0.2, 0.2)).every(value => value === "neutral"));
  assert.equal(camperOverlay(null, 0, 0.2), null);
  assert.equal(camperOverlay(0, NaN, 0.2), null);
  assert.equal(camperOverlay(0, 0, -0.2), null);
});

test("overlay severity follows live state and clears when readings become unavailable", () => {
  const html = fs.readFileSync(path.join(__dirname, "../../main/assets/dashboard.html"), "utf8");
  const script = html.match(/<script>\s*([\s\S]*?)<\/script>/)[1];
  const corners = ["front-left", "front-right", "rear-left", "rear-right"]
    .map(corner => ({ dataset: { corner } }));
  const overlay = element();
  const elements = {};
  const document = {
    querySelector: () => overlay,
    querySelectorAll: () => corners,
    getElementById: id => elements[id] || (elements[id] = element())
  };
  const context = vm.createContext({
    camperOverlay, document, location: { pathname: "/", protocol: "http:", host: "localhost" },
    WebSocket: class {}, setInterval: () => 1, console
  });

  vm.runInContext(script, context);

  vm.runInContext('showOverlay({state:"acceptable", pitch:0.3, roll:0, perfectThreshold:0.2})', context);
  assert.equal(overlay.dataset.severity, "acceptable");
  assert.deepEqual(corners.map(corner => corner.dataset.level), ["high", "high", "low", "low"]);

  vm.runInContext('showOverlay({state:"out_of_level", pitch:0.7, roll:0, perfectThreshold:0.2})', context);
  assert.equal(overlay.dataset.severity, "out_of_level");

  vm.runInContext('showOverlay({state:"out_of_level", pitch:0.7, roll:0.7, perfectThreshold:0.2})', context);
  assert.equal(elements["overlay-summary"].textContent, "High: front left. Low: rear right.");

  vm.runInContext('showOverlay({state:"sensor_error", pitch:null, roll:null, perfectThreshold:0.2})', context);
  assert.equal(overlay.dataset.severity, "unavailable");
  assert.ok(corners.every(corner => corner.dataset.level === "neutral"));
});

test("solar values and connection status distinguish live, stale and disconnected data", () => {
  const html = fs.readFileSync(path.join(__dirname, "../../main/assets/dashboard.html"), "utf8");
  const script = html.match(/<script>\s*([\s\S]*?)<\/script>/)[1];
  const elements = {};
  const document = {
    querySelector: () => element(),
    querySelectorAll: () => [],
    getElementById: id => elements[id] || (elements[id] = element())
  };
  const context = vm.createContext({
    camperOverlay, document, location: { pathname: "/", protocol: "http:", host: "localhost" },
    WebSocket: class {}, setInterval: () => 1, console
  });
  vm.runInContext(script, context);
  vm.runInContext('showSolar({status:"live", solarWatts:0, chargingAmps:2.5, batteryVolts:13.4, batteryPercent:null})', context);
  assert.equal(elements["solar-watts"].textContent, "0W");
  assert.equal(elements["solar-amps"].textContent, "2.50A");
  assert.equal(elements["solar-volts"].textContent, "13.4V");
  assert.equal(elements["solar-percent"].textContent, "--");
  assert.equal(elements["solar-connection"].dataset.live, "true");
  assert.equal(elements["solar-status"].hidden, true);
  vm.runInContext('showSolar({status:"stale", solarWatts:100})', context);
  assert.equal(elements["solar-watts"].textContent, "--");
  assert.equal(elements["solar-connection"].dataset.live, "false");
  assert.equal(elements["solar-status"].hidden, false);
  assert.match(elements["solar-connection"].attributes["aria-label"], /stale/);
  vm.runInContext('showSolar({status:"disconnected", solarWatts:100, detail:"Lost connection"})', context);
  assert.equal(elements["solar-watts"].textContent, "--");
  assert.match(elements["solar-status"].textContent, /Lost connection/);
});

test("propane levels distinguish live, unreliable and stale readings", () => {
  const html = fs.readFileSync(path.join(__dirname, "../../main/assets/dashboard.html"), "utf8");
  const script = html.match(/<script>\s*([\s\S]*?)<\/script>/)[1];
  const elements = {};
  const document = {
    querySelector: () => element(),
    querySelectorAll: () => [],
    getElementById: id => elements[id] || (elements[id] = element()),
    createElement: element
  };
  const context = vm.createContext({
    camperOverlay, document, location: { pathname: "/", protocol: "http:", host: "localhost" },
    WebSocket: class {}, setInterval: () => 1, console
  });
  vm.runInContext(script, context);
  vm.runInContext('showPropane({tanks:[{id:1,status:"live",levelPercent:0,batteryPercent:15,temperatureC:0,ageSeconds:119},{id:2,status:"unreliable",levelPercent:50,batteryPercent:80,ageSeconds:0},{id:3,status:"waiting"}]})', context);
  const cards = elements["propane-tanks"].children;
  assert.equal(cards.length, 3);
  assert.equal(cards[0].children[1].textContent, "0%");
  assert.equal(cards[0].children[1].dataset.estimate, "true");
  const [age, battery, temperature] = cards[0].children[3].children;
  assert.equal(age.children[1].textContent, "1 min");
  assert.match(age.attributes["aria-label"], /1 minute ago/);
  assert.equal(battery.children[0].children[0].style.width, "15%");
  assert.equal(battery.children[1].textContent, "15% LOW");
  assert.match(battery.attributes["aria-label"], /low/);
  assert.equal(temperature.textContent, "0°C");
  assert.match(temperature.attributes["aria-label"], /Sensor temperature/);
  assert.equal(cards[1].children[1].textContent, "--");
  assert.match(cards[1].children[2].textContent, /quality/);
  assert.equal(cards[1].children[3].children[0].children[1].textContent, "0 min");
  assert.equal(cards[2].children[3].children[0].hidden, true);
  vm.runInContext('showPropane({tanks:[{id:1,status:"stale",levelPercent:50,batteryPercent:10,ageSeconds:1860},{id:2,status:"not_configured"},{id:3,status:"waiting"}]})', context);
  assert.equal(cards[0].children[1].textContent, "--");
  assert.equal(cards[0].children[1].dataset.estimate, "false");
  assert.match(cards[0].children[2].textContent, /No recent/);
  assert.equal(age.children[1].textContent, "31 min");
  assert.equal(battery.hidden, true);
  assert.equal(temperature.hidden, true);
  assert.match(cards[1].children[2].textContent, /Select a sensor/);
  vm.runInContext('showPropane({tanks:[{id:2,status:"live",levelPercent:45,batteryPercent:0},{id:3,status:"live",levelPercent:67,batteryPercent:100},{id:4,status:"waiting"}]})', context);
  const renumbered = elements["propane-tanks"].children;
  assert.deepEqual(renumbered.map(card => card.children[0].textContent), ["Tank 1", "Tank 2", "Tank 3"]);
  assert.equal(renumbered[0].children[1].textContent, "45%");
  assert.equal(renumbered[1].children[1].textContent, "67%");
  assert.equal(renumbered[0].children[3].children[1].children[0].children[0].style.width, "0%");
  assert.equal(renumbered[1].children[3].children[1].children[0].children[0].style.width, "100%");
  vm.runInContext('showPropane({tanks:[]})', context);
  assert.equal(elements["propane-tanks"].children.length, 0);
  assert.equal(elements["no-tanks"].hidden, false);
});

test("dashboard hides disabled sources and requests a propane scan", async () => {
  const html = fs.readFileSync(path.join(__dirname, "../../main/assets/dashboard.html"), "utf8");
  const script = html.match(/<script>\s*([\s\S]*?)<\/script>/)[1];
  const elements = {};
  const document = {
    querySelector: () => element(),
    querySelectorAll: () => [],
    getElementById: id => elements[id] || (elements[id] = element()),
    createElement: element
  };
  const requests = [];
  const fetch = async (url, options) => { requests.push([url, JSON.parse(options.body)]); return { ok: true }; };
  const context = vm.createContext({
    camperOverlay, document, fetch, location: { pathname: "/", protocol: "http:", host: "localhost" },
    WebSocket: class {}, setInterval: () => 1, console
  });
  vm.runInContext(script, context);
  vm.runInContext('show({hasSolar:false, hasPropane:true, state:"perfect", propane:{scanStatus:"sleeping"}})', context);
  assert.equal(elements["solar-panel"].hidden, true);
  assert.equal(elements["propane-panel"].hidden, false);
  await vm.runInContext("refreshPropane()", context);
  assert.deepEqual(requests[0], ["/api/command", { action: "scan_propane" }]);
});

test("companion levelling view keeps outdated readings amber without a live overlay", () => {
  const html = fs.readFileSync(path.join(__dirname, "../../main/assets/dashboard.html"), "utf8");
  const script = html.match(/<script>\s*([\s\S]*?)<\/script>/)[1];
  const elements = {};
  const overlay = element();
  const settings = element();
  let clicks = 0;
  const document = {
    body: { classList: { add() {} } },
    querySelector: selector => selector === ".settings-link" ? settings : overlay,
    querySelectorAll: () => [],
    getElementById: id => elements[id] || (elements[id] = element()),
    createElement: element
  };
  const propanePanel = document.getElementById("propane-panel");
  propanePanel.addEventListener = () => clicks++;
  const window = {};
  const context = vm.createContext({
    camperOverlay, document, window, location: { pathname: "/", origin: "https://appassets.androidplatform.net" },
    WebSocket: class { constructor() { throw new Error("Unexpected WebSocket"); } },
    console
  });
  vm.runInContext(script, context);
  assert.equal(clicks, 0);
  assert.equal(settings.href, "camperhub://companion-settings");
  assert.equal(elements["propane-scan-status"].hidden, true);
  assert.equal(elements["page-link"].hidden, true);
  window.companionUpdate({
    state: "perfect", pitch: 1, roll: 0, perfectThreshold: 0.2
  }, true, "");
  assert.equal(elements.pitch.textContent, "+1.0°");
  assert.equal(elements.roll.textContent, "0.0°");
  assert.equal(elements.pitch.dataset.stale, "false");
  window.companionUpdate({ state: "perfect", pitch: 1, roll: 0, perfectThreshold: 0.2 }, false, "Disconnected");
  assert.equal(elements.pitch.textContent, "+1.0°");
  assert.equal(elements.roll.textContent, "0.0°");
  assert.equal(elements.pitch.dataset.stale, "true");
  assert.equal(elements.roll.dataset.stale, "true");
  assert.equal(elements.state.textContent, "Disconnected");
  assert.equal(elements.state.dataset.connectionError, "true");
  assert.equal(overlay.dataset.severity, "unavailable");
  window.companionUpdate({ state: "acceptable", pitch: -0.5, roll: 0.1, perfectThreshold: 0.2 }, true, "");
  assert.equal(elements.pitch.dataset.stale, "false");
  assert.equal(elements.pitch.textContent, "-0.5°");
  assert.equal(elements.state.dataset.connectionError, "false");
  assert.equal(overlay.dataset.severity, "acceptable");
  window.companionUpdate(null, false, "Disconnected");
  assert.equal(elements.pitch.textContent, "--");
  assert.equal(elements.roll.textContent, "--");
  assert.equal(elements.state.textContent, "Disconnected");
  assert.equal(elements.server.textContent, "Disconnected");
  assert.equal(elements.server.hidden, false);
});

test("custom image updates both the illustration and its overlay mask", () => {
  const html = fs.readFileSync(path.join(__dirname, "../../main/assets/dashboard.html"), "utf8");
  const script = html.match(/<script>\s*([\s\S]*?)<\/script>/)[1];
  const elements = {};
  const overlay = element();
  const document = {
    querySelector: () => overlay,
    querySelectorAll: () => [],
    getElementById: id => elements[id] || (elements[id] = element()),
    createElement: element
  };
  const context = vm.createContext({
    camperOverlay, document, location: { pathname: "/", protocol: "http:", host: "localhost" },
    WebSocket: class {}, setInterval: () => 1, console
  });
  vm.runInContext(script, context);
  vm.runInContext("showImage(42)", context);
  assert.equal(elements["camper-image"].src, "/Camper.png?v=42");
  assert.equal(overlay.style.maskImage, 'url("/Camper.png?v=42")');
  assert.equal(overlay.style.webkitMaskImage, 'url("/Camper.png?v=42")');
});

test("fallback failures retain readings and late polls cannot overwrite newer updates", async () => {
  const html = fs.readFileSync(path.join(__dirname, "../../main/assets/dashboard.html"), "utf8");
  const script = html.match(/<script>\s*([\s\S]*?)<\/script>/)[1];
  const elements = {};
  const document = {
    querySelector: () => element(),
    querySelectorAll: () => [],
    getElementById: id => elements[id] || (elements[id] = element()),
    createElement: element
  };
  let now = 10000;
  let socket;
  class FakeWebSocket {
    static CONNECTING = 0;
    static OPEN = 1;
    static CLOSED = 3;
    constructor() { socket = this; this.readyState = FakeWebSocket.OPEN; }
    close() { this.readyState = FakeWebSocket.CLOSED; }
  }
  const requests = [];
  const fetch = () => new Promise((resolve, reject) => requests.push({ resolve, reject }));
  const context = vm.createContext({
    camperOverlay, document, fetch, location: { pathname: "/", protocol: "http:", host: "localhost" },
    WebSocket: FakeWebSocket, Date: { now: () => now }, AbortController,
    setInterval: () => 1, clearInterval() {}, setTimeout: () => 1, clearTimeout() {},
    console: { error() {} }
  });
  vm.runInContext(script, context);
  const status = pitch => JSON.stringify({
    state: "perfect", pitch, roll: 0, perfectThreshold: 0.4,
    solar: { status: "live", solarWatts: 42 }, propane: { tanks: [{id:1,status:"live",levelPercent:85}] }
  });
  socket.onmessage({ data: status(1) });
  socket.readyState = FakeWebSocket.CLOSED;
  socket.onclose();
  assert.equal(elements.server.textContent, "Server connected");
  assert.equal(elements.server.hidden, true);
  now += 3000;
  requests[0].reject(new Error("network unavailable"));
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(elements.pitch.textContent, "+1.0°");
  assert.equal(elements["solar-watts"].textContent, "42W");
  assert.equal(elements["propane-tanks"].children[0].children[1].textContent, "85%");
  assert.match(elements.server.textContent, /outdated/);
  assert.equal(elements.server.hidden, false);
  const polling = vm.runInContext("poll()", context);
  socket.onmessage({ data: status(2) });
  requests[1].resolve({ ok: true, json: async () => JSON.parse(status(1)) });
  await polling;
  assert.equal(elements.pitch.textContent, "+2.0°");
  assert.equal(elements.server.textContent, "Server connected");
});
