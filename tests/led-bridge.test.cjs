const vm = require('node:vm');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const sent = [];
let tick, button;
const header = {
  lastElementChild: {},
  insertBefore(el) { button = el; }
};
let click;
const sandbox = {
  window: { PF_DRIVER_ID: 12, PaaFartenLed: { postMessage: (s) => sent.push(JSON.parse(s)) } },
  document: {
    querySelector(s) { return s === '.nav-header span' ? { textContent: '  Søren Hansen ' } : header; },
    getElementById() { return button; },
    createElement() { return {style:{},setAttribute(){},addEventListener(_,fn){click=fn;}}; },
    addEventListener(){}
  },
  workday: null, selectedBus: {bus_reg: 'AB12345'}, setInterval(fn){tick=fn;}
};
vm.createContext(sandbox);
vm.runInContext(fs.readFileSync('app/src/main/assets/led-bridge.js','utf8'),sandbox);
assert.equal(button.textContent,'LED');
assert.equal(sent.at(-1).status,'');
assert.equal(sent.at(-1).firstName,'Søren');
sandbox.workday = {id: 42, status:'active', bus_reg:'AB12345'};
tick();
assert.equal(sent.at(-1).status,'active');
assert.equal(sent.at(-1).day,'42');
assert.equal(sent.at(-1).bus,'AB12345');
sandbox.workday.on_pause = 1;
tick();
assert.equal(sent.at(-1).status,'active');
sandbox.selectedBus = null; tick();
assert.equal(sent.at(-1).bus,'AB12345');
sandbox.workday.status='done'; tick();
assert.equal(sent.at(-1).status,'done');
click(); assert.equal(sent.at(-1).action,'settings');
console.log('LED bridge: start, pause, bus fallback, end, settings, first name OK');
