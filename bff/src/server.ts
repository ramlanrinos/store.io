import { createApp } from "./app.js";
import { loadConfig } from "./config.js";
import { SessionStore } from "./session/store.js";

const config = loadConfig();
const store = new SessionStore(config.sessionIdleMs, config.sessionAbsoluteMs);
// Remove expired sessions every minute. unref() so the timer never keeps the process alive.
setInterval(() => store.sweep(), 60_000).unref();

createApp(config, { store }).listen(config.port, () => {
  console.log(`bff listening on port ${config.port}`);
});
