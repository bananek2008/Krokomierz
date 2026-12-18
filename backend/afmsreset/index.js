import pg from "pg";
import { createHash, timingSafeEqual } from "node:crypto";

const pool = new pg.Pool({ connectionString: process.env.DATABASE_URL, max: 3, idleTimeoutMillis: 10000 });
const RESET_CODE_SHA256 = "f363560f1183b7be9acecf415ebe35899aa1cef0d26df5a541517582199592b7";
const OWNER_EMAIL = "bartoszekyt79@gmail.com";

function json(body, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" } });
}
function codeMatches(value) {
  if (typeof value !== "string") return false;
  const digest = Buffer.from(createHash("sha256").update(value).digest("hex"), "utf8");
  const expected = Buffer.from(RESET_CODE_SHA256, "utf8");
  return digest.length === expected.length && timingSafeEqual(digest, expected);
}
async function authenticate(request) {
  const authorization = request.headers.get("authorization") || "";
  if (!authorization.toLowerCase().startsWith("bearer ")) return null;
  const token = authorization.slice(7).trim();
  if (!token) return null;
  const tokenHash = createHash("sha256").update(token).digest("hex");
  const result = await pool.query(
    "SELECT u.id, u.email, u.role FROM app_sessions s JOIN app_users u ON u.id=s.user_id WHERE s.token_hash=$1 AND s.revoked_at IS NULL AND s.expires_at>now() LIMIT 1",
    [tokenHash]
  );
  if (!result.rows.length) return null;
  const user = result.rows[0];
  return String(user.email).toLowerCase() === OWNER_EMAIL || user.role === "admin" ? user : null;
}
async function refreshRecord(client, userId) {
  await client.query(
    "INSERT INTO personal_records(user_id,best_daily_steps,best_daily_date,updated_at) SELECT $1,COALESCE((SELECT MAX(steps) FROM daily_activity WHERE user_id=$1),0),(SELECT activity_date FROM daily_activity WHERE user_id=$1 ORDER BY steps DESC,activity_date DESC LIMIT 1),now() ON CONFLICT(user_id) DO UPDATE SET best_daily_steps=EXCLUDED.best_daily_steps,best_daily_date=EXCLUDED.best_daily_date,updated_at=now()",
    [userId]
  );
}
async function resetSteps(user, payload) {
  const mode = payload.mode;
  const date = typeof payload.date === "string" && /^\d{4}-\d{2}-\d{2}$/.test(payload.date) ? payload.date : new Date().toISOString().slice(0,10);
  const client = await pool.connect();
  try {
    await client.query("BEGIN");
    if (mode === "daily") {
      await client.query("UPDATE daily_activity SET steps=0,distance_m=0,calories_kcal=0,active_minutes=0,updated_at=now() WHERE user_id=$1 AND activity_date=$2::date", [user.id,date]);
      await refreshRecord(client,user.id);
    } else if (mode === "all") {
      await client.query("UPDATE daily_activity SET steps=0,distance_m=0,calories_kcal=0,active_minutes=0,updated_at=now() WHERE user_id=$1", [user.id]);
      await client.query("UPDATE walking_routes SET steps=0 WHERE user_id=$1", [user.id]);
      await client.query("DELETE FROM sensor_checkpoints WHERE user_id=$1", [user.id]);
      await refreshRecord(client,user.id);
    } else if (mode === "account") {
      await client.query("DELETE FROM daily_activity WHERE user_id=$1", [user.id]);
      await client.query("DELETE FROM personal_records WHERE user_id=$1", [user.id]);
      await client.query("DELETE FROM sensor_checkpoints WHERE user_id=$1", [user.id]);
      await client.query("DELETE FROM city_visits WHERE user_id=$1", [user.id]);
      await client.query("DELETE FROM diary_entries WHERE user_id=$1", [user.id]);
      await client.query("DELETE FROM saved_places WHERE user_id=$1", [user.id]);
      await client.query("DELETE FROM walking_routes WHERE user_id=$1", [user.id]);
      await client.query("DELETE FROM achievement_unlocks WHERE user_id=$1", [user.id]);
      await client.query("DELETE FROM admin_trips WHERE created_by=$1", [user.id]);
      await client.query("INSERT INTO user_settings(user_id,stride_length_cm,weight_kg,low_power_mode,notifications_enabled,updated_at) VALUES($1,72,NULL,false,true,now()) ON CONFLICT(user_id) DO UPDATE SET stride_length_cm=72,weight_kg=NULL,low_power_mode=false,notifications_enabled=true,updated_at=now()", [user.id]);
    } else {
      await client.query("ROLLBACK");
      return { error: "Nieznany rodzaj resetu." };
    }
    await client.query("COMMIT");
    return { ok: true, mode, date: mode === "daily" ? date : null };
  } catch (error) {
    await client.query("ROLLBACK").catch(() => {});
    throw error;
  } finally {
    client.release();
  }
}
export default {
  async fetch(request) {
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/health") return json({ ok: true, service: "afmsreset" });
    if (request.method !== "POST" || url.pathname !== "/v1/admin/reset-steps") return json({ error: "Not found" },404);
    try {
      const user = await authenticate(request);
      if (!user) return json({ error: "Brak uprawnień administratora lub nieważna sesja." },403);
      let payload;
      try { payload = await request.json(); } catch { return json({ error: "Nieprawidłowe dane żądania." },400); }
      if (!codeMatches(payload.code)) return json({ error: "Nieprawidłowy kod administratora." },403);
      const result = await resetSteps(user,payload);
      return result.error ? json(result,400) : json(result);
    } catch (error) {
      console.error("[afmsreset]",error);
      return json({ error: "Nie udało się wykonać resetu." },500);
    }
  }
};
