(async function (command, input, confirm) {
  "use strict";
  const {worlds, storage, canPlay} = input;
  const state = Object.assign(Object.create(null), storage);
  let message = "";
  const ctx = {
    worlds: {
      async list() {
        if (!worlds) throw Error("缺少 worlds.read 权限");
        return worlds.map(w => ({...w}));
      },
      async requestPlay(id) {
        if (!canPlay) throw Error("缺少 worlds.requestPlay 权限");
        const index = worlds.findIndex(w => w.id === id);
        if (index < 0) throw Error("存档不存在");
        return confirm(index);
      }
    },
    storage: {
      async get(key) { return state[key]; },
      async set(key, value) { state[key] = value; }
    },
    ui: {
      async toast(text) { message = String(text).slice(0, 160); }
    }
  };
  if (input.api !== 2 && input.api !== 3) {
    await command(ctx);
    return JSON.stringify({storage: state, message});
  }

  // Only the host-selected command may run. Each event gets a fresh VM.
  const handlers = new Map();
  const listeners = new Map();
  await command(Object.freeze({
    ...(input.api === 3 ? {on(name, handler) {
      if (typeof handler !== "function" || listeners.has(name)) throw Error("Invalid event handler");
      listeners.set(name, handler);
    }} : {}),
    registerCommand(id, handler) {
      if (typeof handler !== "function" || typeof id !== "string" || handlers.has(id))
        throw Error("Invalid or duplicate command");
      handlers.set(id, handler);
    }
  }));
  const handle = input.trigger ? listeners.get(input.trigger) : handlers.get(input.command);
  if (!handle) throw Error("Command not registered");
  let panel;
  ctx.event = input.event;
  ctx.position = input.position;
  ctx.game = input.game;
  ctx.settings = Object.freeze(input.settings);
  ctx.ui.render = items => { panel = items; };
  ctx.mods = { async list() {
    if (!input.mods) throw Error("mods.read unavailable");
    return input.mods.map(m => ({...m}));
  }};
  ctx.instance = { async get() {
    if (!input.instance) throw Error("instance.read unavailable");
    return {...input.instance};
  }};
  ctx.crash = { async summary() {
    if (input.crash === undefined) throw Error("crash.read unavailable");
    return input.crash;
  }};
  if (input.api === 3) {
    const shared = Object.assign(Object.create(null), input.shared);
    let exported, trace = "";
    ctx.trigger = input.trigger ? {name:input.trigger, at:input.at} : null;
    ctx.shared = {
      async get(key) { return shared[key]; },
      async set(key, value) { shared[key] = value; }
    };
    ctx.services = {
      read(id) { return Object.hasOwn(input.services, id) ? input.services[id] : undefined; },
      publish(data) {
        if (!input.provides) throw Error("Service not declared");
        exported = data;
      }
    };
    ctx.files = { async list(folder) {
      if (!Object.hasOwn(input.files, folder)) throw Error("Directory unavailable");
      return input.files[folder];
    }};
    ctx.http = { async get() {
      if (!input.response) throw Error("HTTP unavailable");
      return input.response;
    }};
    ctx.log = text => { trace = String(text).slice(0,240); };
    if (input.trigger) {
      delete ctx.ui;
      delete ctx.storage;
    }
    await handle(ctx);
    return JSON.stringify({storage:state, message, panel, shared, exported, trace});
  }
  await handle(ctx);
  return JSON.stringify({storage: state, message, panel});
})
