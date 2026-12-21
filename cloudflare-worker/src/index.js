/**
 * Kol Harav — Cloudflare Worker for verified Israeli rabbi-channel search.
 *
 * Required secret:
 *   npx wrangler secret put YOUTUBE_API_KEY
 *
 * GET /?q=הרב%20...
 * Returns { ok: true, items: [{ channelName, channelId, countryCode }] }
 */
const json = (body, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "access-control-allow-origin": "*",
      "access-control-allow-methods": "GET, OPTIONS",
      "access-control-allow-headers": "content-type",
      "cache-control": "no-store",
    },
  });

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") {
      return new Response(null, {
        status: 204,
        headers: {
          "access-control-allow-origin": "*",
          "access-control-allow-methods": "GET, OPTIONS",
          "access-control-allow-headers": "content-type",
        },
      });
    }
    if (request.method !== "GET") return json({ ok: false, error: "method_not_allowed" }, 405);

    const url = new URL(request.url);
    if (url.pathname === "/health") {
      return json({
        ok: true,
        service: "kol-harav-rabbi-search",
        apiKeyConfigured: Boolean(env.YOUTUBE_API_KEY),
      });
    }

    const apiKey = env.YOUTUBE_API_KEY;
    if (!apiKey) return json({ ok: false, error: "server_api_key_missing" }, 500);

    const query = (url.searchParams.get("q") || "").trim();
    if (!query.startsWith("הרב") || query.length <= 3) {
      return json({ ok: false, error: "query_must_start_with_הרב" }, 400);
    }

    // Cache successful searches briefly to reduce repeat calls to YouTube API.
    const cache = caches.default;
    const cacheKey = new Request(url.toString(), { method: "GET" });
    const cached = await cache.match(cacheKey);
    if (cached) return cached;

    try {
      const searchUrl = new URL("https://www.googleapis.com/youtube/v3/search");
      searchUrl.search = new URLSearchParams({
        part: "snippet",
        type: "channel",
        maxResults: "25",
        q: query,
        key: apiKey,
      }).toString();

      const searchResponse = await fetch(searchUrl.toString());
      const searchBody = await searchResponse.json();
      if (!searchResponse.ok) {
        return json({
          ok: false,
          error: "youtube_search_failed",
          upstreamStatus: searchResponse.status,
          message: searchBody?.error?.message || "YouTube search request failed",
        }, 502);
      }

      const ids = (searchBody.items || [])
        .map((item) => item?.id?.channelId)
        .filter((id) => typeof id === "string" && id.length > 0);

      if (!ids.length) return json({ ok: true, items: [] });

      const channelUrl = new URL("https://www.googleapis.com/youtube/v3/channels");
      channelUrl.search = new URLSearchParams({
        part: "snippet",
        id: ids.join(","),
        key: apiKey,
      }).toString();

      const channelResponse = await fetch(channelUrl.toString());
      const channelBody = await channelResponse.json();
      if (!channelResponse.ok) {
        return json({
          ok: false,
          error: "youtube_channels_failed",
          upstreamStatus: channelResponse.status,
          message: channelBody?.error?.message || "YouTube channel lookup failed",
        }, 502);
      }

      // Strict approval: title must start with "הרב" AND country must explicitly be IL.
      const items = (channelBody.items || [])
        .map((channel) => {
          const title = (channel?.snippet?.title || "").trim();
          const country = (channel?.snippet?.country || "").toUpperCase();
          const channelId = channel?.id || "";
          if (!title.startsWith("הרב") || country !== "IL" || !channelId) return null;
          return { channelName: title, channelId, countryCode: "IL" };
        })
        .filter(Boolean);

      const response = json({ ok: true, items });
      const headers = new Headers(response.headers);
      headers.set("cache-control", "public, max-age=300");
      const cacheable = new Response(response.body, {
        status: response.status,
        headers,
      });
      await cache.put(cacheKey, cacheable.clone());
      return cacheable;
    } catch (error) {
      return json({
        ok: false,
        error: "worker_internal_error",
        message: String(error?.message || error),
      }, 500);
    }
  },
};
