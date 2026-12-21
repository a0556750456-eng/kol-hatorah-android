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
    const apiKey = env.YOUTUBE_API_KEY;

    if (url.pathname === "/videos") {
      if (!apiKey) return json({ ok: false, error: "server_api_key_missing" }, 500);
      const rawIds = (url.searchParams.get("channelIds") || "").split(",").map((id) => id.trim()).filter(Boolean);
      const channelIds = [...new Set(rawIds)].filter((id) => /^UC[A-Za-z0-9_-]{10,}$/.test(id)).slice(0, 20);
      if (!channelIds.length) return json({ ok: false, error: "approved_channel_ids_required" }, 400);

      const cacheKey = new Request(url.toString(), { method: "GET" });
      const cached = await caches.default.match(cacheKey);
      if (cached) return cached;

      try {
        const channelsUrl = new URL("https://www.googleapis.com/youtube/v3/channels");
        channelsUrl.search = new URLSearchParams({
          part: "snippet,contentDetails",
          id: channelIds.join(","),
          key: apiKey,
        }).toString();
        const channelsResponse = await fetch(channelsUrl.toString());
        const channelsBody = await channelsResponse.json();
        if (!channelsResponse.ok) {
          return json({ ok: false, error: "youtube_channels_failed", message: channelsBody?.error?.message || "Channel lookup failed" }, 502);
        }

        const approved = (channelsBody.items || []).filter((channel) =>
          channelIds.includes(channel.id) &&
          (channel.snippet?.title || "").trim().startsWith("הרב") &&
          (channel.snippet?.country || "").toUpperCase() === "IL"
        );
        const allowedIds = new Set(approved.map((channel) => channel.id));
        const uploads = approved.map((channel) => ({
          channelId: channel.id,
          channelName: channel.snippet.title,
          playlistId: channel.contentDetails?.relatedPlaylists?.uploads,
        })).filter((channel) => channel.playlistId);

        const playlistResults = await Promise.all(uploads.map(async (channel) => {
          const playlistUrl = new URL("https://www.googleapis.com/youtube/v3/playlistItems");
          playlistUrl.search = new URLSearchParams({
            part: "snippet,contentDetails",
            playlistId: channel.playlistId,
            maxResults: "15",
            key: apiKey,
          }).toString();
          const response = await fetch(playlistUrl.toString());
          const body = await response.json();
          if (!response.ok) throw new Error(body?.error?.message || "Playlist lookup failed");
          return (body.items || []).map((entry) => ({
            videoId: entry.contentDetails?.videoId,
            channelId: channel.channelId,
            channelName: channel.channelName,
          })).filter((entry) => entry.videoId);
        }));
        const candidates = playlistResults.flat();
        const videoIds = [...new Set(candidates.map((item) => item.videoId))].slice(0, 50);
        if (!videoIds.length) return json({ ok: true, items: [] });

        const videosUrl = new URL("https://www.googleapis.com/youtube/v3/videos");
        videosUrl.search = new URLSearchParams({
          part: "snippet,contentDetails,status",
          id: videoIds.join(","),
          key: apiKey,
        }).toString();
        const videosResponse = await fetch(videosUrl.toString());
        const videosBody = await videosResponse.json();
        if (!videosResponse.ok) {
          return json({ ok: false, error: "youtube_videos_failed", message: videosBody?.error?.message || "Video lookup failed" }, 502);
        }

        const durationSeconds = (iso) => {
          const match = /^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?$/.exec(iso || "");
          if (!match) return 0;
          return Number(match[1] || 0) * 3600 + Number(match[2] || 0) * 60 + Number(match[3] || 0);
        };
        const candidateMap = new Map(candidates.map((item) => [item.videoId, item]));
        const items = (videosBody.items || []).map((video) => {
          const owner = candidateMap.get(video.id);
          const snippet = video.snippet || {};
          const channelId = snippet.channelId || owner?.channelId || "";
          const channel = approved.find((item) => item.id === channelId);
          const duration = durationSeconds(video.contentDetails?.duration);
          if (!owner || !allowedIds.has(channelId) || !channel || video.status?.privacyStatus !== "public" || duration <= 0) return null;
          return {
            videoId: video.id,
            channelId,
            channelName: channel.snippet.title,
            title: snippet.title || "שיעור",
            durationSeconds: duration,
            thumbnailUrl: snippet.thumbnails?.medium?.url || snippet.thumbnails?.default?.url || "",
            publishedAt: snippet.publishedAt || "",
          };
        }).filter(Boolean).sort((a, b) => b.publishedAt.localeCompare(a.publishedAt));

        const response = json({ ok: true, items });
        const headers = new Headers(response.headers);
        headers.set("cache-control", "public, max-age=300");
        const cacheable = new Response(response.body, { status: response.status, headers });
        await caches.default.put(cacheKey, cacheable.clone());
        return cacheable;
      } catch (error) {
        return json({ ok: false, error: "video_feed_failed", message: String(error?.message || error) }, 502);
      }
    }

    if (url.pathname === "/health") {
      return json({
        ok: true,
        service: "kol-harav-rabbi-search",
        apiKeyConfigured: Boolean(env.YOUTUBE_API_KEY),
      });
    }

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
