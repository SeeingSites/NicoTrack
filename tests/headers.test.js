// The content security policy travels in the page, because the app is static files on a host
// that cannot send headers. These tests keep it there, and keep it strict.
const { test } = require("node:test");
const assert = require("node:assert");
const { readFileSync } = require("node:fs");
const { join } = require("node:path");

const html = readFileSync(join(__dirname, "..", "web", "index.html"), "utf8");
const match = html.match(/<meta http-equiv="Content-Security-Policy" content="([^"]+)">/);

test("the page carries a content security policy", () => {
  assert.ok(match, "no Content-Security-Policy meta tag in web/index.html");
});

test("nothing may be loaded from anywhere else", () => {
  const csp = match[1];
  assert.match(csp, /default-src 'self'/);
  assert.match(csp, /script-src 'self'(;|$)/, "scripts must come from this origin alone");
  assert.match(csp, /connect-src 'self'(;|$)/, "the app talks to nobody: data stays on the device");
  assert.match(csp, /object-src 'none'/);
  assert.match(csp, /base-uri 'self'/);
  assert.match(csp, /form-action 'self'/);
});

test("the page's own styles still work, and no remote stylesheet does", () => {
  const csp = match[1];
  // The page carries a long inline <style> block, so 'unsafe-inline' is needed for styles -
  // and only for styles. No host is allowed in style-src.
  assert.match(csp, /style-src 'self' 'unsafe-inline'(;|$)/);
  assert.doesNotMatch(csp, /style-src[^;]*https:/);
  assert.doesNotMatch(csp, /font-src[^;]*https:/);
});

test("scripts are vendored, so no script host is allowed", () => {
  const csp = match[1];
  assert.doesNotMatch(csp, /script-src[^;]*https:/);
  assert.doesNotMatch(csp, /script-src[^;]*'unsafe-inline'/);
  assert.doesNotMatch(csp, /script-src[^;]*'unsafe-eval'/);
  // Chart.js is in the repository, not on a CDN.
  assert.match(html, /<script src="vendor\/chart\.umd\.js">/);
});

test("the service worker and the manifest are allowed", () => {
  const csp = match[1];
  assert.match(csp, /worker-src 'self'/);
  assert.match(csp, /manifest-src 'self'/);
});
