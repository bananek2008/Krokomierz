import pg from "pg";
import { createHash } from "node:crypto";

const pool = new pg.Pool({ connectionString: process.env.DATABASE_URL, max: 3, idleTimeoutMillis: 10000 });
const OWNER = "bartoszekyt79@gmail.com";
const PATHS = new Set(["/native-home", "/native-stats", "/native-map", "/native-diary", "/native-more"]);
const TYPES = new Set(["text", "image", "button", "panel", "shape"]);
const ACTIONS = new Set(["open", "close", "toggle"]);
const OPEN = new Set(["fade", "slide-up", "zoom", "none"]);
const CLICK = new Set(["press", "pulse", "none"]);
const STYLES = new Set(["color","backgroundColor","borderColor","borderWidth","borderRadius","fontSize","fontWeight","textAlign","opacity","boxShadow","textShadow","objectFit","objectPosition","width","height","rotate","translate","scale","padding","letterSpacing","minWidth","maxWidth","minHeight","maxHeight"]);

function json(body, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store", "x-content-type-options": "nosniff" } });
}
function obj(v) { return v !== null && typeof v === "object" && !Array.isArray(v); }
function text(v, max) { return typeof v === "string" ? v.replace(/\u0000/g, "").slice(0, max) : ""; }
function cleanImage(v) {
  if (v == null || v === "") return null;
  if (typeof v !== "string" || v.length > 2700000) return null;
  return /^data:image\/(?:png|jpeg|webp|gif);base64,[A-Za-z0-9+/=]+$/.test(v) ? v : null;
}
function cleanHref(v) {
  if (typeof v !== "string") return "";
  const s = v.trim();
  return s.length <= 2048 && ((s.startsWith("/") && !s.startsWith("//")) || /^https:\/\//i.test(s)) ? s : "";
}
function cleanStyle(v) {
  if (!obj(v)) return {};
  const out = {};
  for (const [k, raw] of Object.entries(v)) {
    if (!STYLES.has(k) || (typeof raw !== "string" && typeof raw !== "number")) continue;
    const s = String(raw).trim();
    if (s && s.length <= 128 && !/url\s*\(|expression\s*\(|javascript:|[<>]/i.test(s)) out[k] = s;
  }
  return out;
}
function cleanDoc(input) {
  if (!obj(input) || !obj(input.elements) || Object.keys(input.elements).length > 250) return null;
  const elements = {};
  for (const [id, raw] of Object.entries(input.elements)) {
    if (!id || id.length > 120 || !obj(raw)) continue;
    const item = { style: cleanStyle(raw.style) };
    for (const key of ["hidden", "deleted", "countdown"]) if (typeof raw[key] === "boolean") item[key] = raw[key];
    if (raw.text != null) item.text = text(raw.text, 2000);
    if (raw.countdownEnd != null) item.countdownEnd = text(raw.countdownEnd, 64);
    if (raw.image != null) item.image = cleanImage(raw.image);
    if (raw.href != null) item.href = cleanHref(raw.href);
    if (ACTIONS.has(raw.action)) item.action = raw.action;
    if (raw.targetId != null) item.targetId = text(raw.targetId, 120);
    if (OPEN.has(raw.openAnimation)) item.openAnimation = raw.openAnimation;
    if (CLICK.has(raw.clickAnimation)) item.clickAnimation = raw.clickAnimation;
    if (raw.created != null) {
      const c = raw.created;
      if (!obj(c) || !TYPES.has(c.type)) continue;
      const number = (v, fallback, min, max) => Number.isFinite(Number(v)) ? Math.max(min, Math.min(max, Math.round(Number(v)))) : fallback;
      item.created = {
        type: c.type, text: text(c.text, 2000), image: cleanImage(c.image), href: cleanHref(c.href),
        x: number(c.x, 24, -1000, 1000), y: number(c.y, 24, -1000, 1800),
        width: number(c.width, 220, 24, 1200), height: number(c.height, 72, 24, 1200),
      };
      if (c.parentId != null) item.created.parentId = text(c.parentId, 120);
    }
    elements[id] = item;
  }
  return { elements };
}
async function auth(req) {
  const header = req.headers.get("authorization") || "";
  if (!header.toLowerCase().startsWith("bearer ")) return null;
  const token = header.slice(7).trim();
  if (!token || token.length > 4096) return null;
  const hash = createHash("sha256").update(token).digest("hex");
  const result = await pool.query("SELECT u.id,u.email,u.role FROM public.app_sessions s JOIN public.app_users u ON u.id=s.user_id WHERE s.token_hash=$1 AND s.revoked_at IS NULL AND s.expires_at>now() LIMIT 1", [hash]);
  return result.rows[0] || null;
}
function isAdmin(user) { return !!user && (String(user.email || "").toLowerCase() === OWNER || String(user.role || "").toLowerCase() === "admin"); }
async function uiGet(req) {
  const path = new URL(req.url).searchParams.get("path") || "/native-home";
  if (!PATHS.has(path)) return json({ error: "invalid_path" }, 400);
  const result = await pool.query("SELECT document,updated_at FROM public.app_ui_documents WHERE path=$1 LIMIT 1", [path]);
  const row = result.rows[0];
  return json({ document: row ? row.document : { elements: {} }, updatedAt: row ? row.updated_at : null, path });
}
async function uiSave(req, user) {
  if (!isAdmin(user)) return json({ error: "forbidden" }, 403);
  let input;
  try { input = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  if (!PATHS.has(input.path)) return json({ error: "invalid_path" }, 400);
  const doc = cleanDoc(input.document);
  if (!doc) return json({ error: "invalid_document" }, 400);
  const value = JSON.stringify(doc);
  if (Buffer.byteLength(value, "utf8") > 3400000) return json({ error: "document_too_large" }, 413);
  await pool.query("INSERT INTO public.app_ui_documents(path,document,updated_by,updated_at) VALUES($1,$2::jsonb,$3,now()) ON CONFLICT(path) DO UPDATE SET document=EXCLUDED.document,updated_by=EXCLUDED.updated_by,updated_at=now()", [input.path, value, user.id]);
  return json({ ok: true, path: input.path, count: Object.keys(doc.elements).length });
}
async function checkpoint(req, user, save) {
  if (!save) {
    const url = new URL(req.url);
    const device = text(url.searchParams.get("device_id"), 128);
    const boot = text(url.searchParams.get("boot_session_id"), 128);
    if (!device || !boot) return json({ error: "invalid_checkpoint_key" }, 400);
    const result = await pool.query("SELECT sensor_total,lifetime_total,recorded_at FROM public.sensor_checkpoints WHERE user_id=$1 AND device_id=$2 AND boot_session_id=$3 ORDER BY recorded_at DESC,id DESC LIMIT 1", [user.id, device, boot]);
    const row = result.rows[0];
    return json({ checkpoint: row ? { sensorTotal: Number(row.sensor_total), lifetimeTotal: Number(row.lifetime_total), recordedAt: row.recorded_at } : null });
  }
  let input;
  try { input = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const device = text(input.deviceId, 128), boot = text(input.bootSessionId, 128);
  const sensor = Number(input.sensorTotal), lifetime = Number(input.lifetimeTotal);
  if (!device || !boot || !Number.isSafeInteger(sensor) || sensor < 0 || !Number.isSafeInteger(lifetime) || lifetime < 0) return json({ error: "invalid_checkpoint" }, 400);
  const previous = await pool.query("SELECT sensor_total,lifetime_total,recorded_at FROM public.sensor_checkpoints WHERE user_id=$1 AND device_id=$2 AND boot_session_id=$3 ORDER BY recorded_at DESC,id DESC LIMIT 1", [user.id, device, boot]);
  const row = previous.rows[0];
  if (row && Date.now() - new Date(row.recorded_at).getTime() < 60000) return json({ ok: true, skipped: true });
  if (row && (sensor < Number(row.sensor_total) || lifetime < Number(row.lifetime_total))) return json({ error: "checkpoint_regression" }, 409);
  await pool.query("INSERT INTO public.sensor_checkpoints(user_id,device_id,boot_session_id,sensor_total,lifetime_total) VALUES($1,$2,$3,$4,$5)", [user.id, device, boot, sensor, lifetime]);
  return json({ ok: true });
}
export default {
  async fetch(req) {
    const url = new URL(req.url);
    if (req.method === "GET" && url.pathname === "/health") return json({ ok: true, service: "afmsui" });
    const ui = url.pathname === "/v1/ui-editor";
    const cp = url.pathname === "/v1/sensor/checkpoint";
    if (!ui && !cp) return json({ error: "not_found" }, 404);
    try {
      const user = await auth(req);
      if (!user) return json({ error: "unauthorized" }, 401);
      if (ui && req.method === "GET") return await uiGet(req);
      if (ui && req.method === "POST") return await uiSave(req, user);
      if (cp && req.method === "GET") return await checkpoint(req, user, false);
      if (cp && req.method === "POST") return await checkpoint(req, user, true);
      return json({ error: "method_not_allowed" }, 405);
    } catch (error) {
      console.error("[afmsui] request failed", error);
      return json({ error: "internal_error" }, 500);
    }
  },
};
