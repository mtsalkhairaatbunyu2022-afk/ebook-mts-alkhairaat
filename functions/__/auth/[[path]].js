const FIREBASE_AUTH_ORIGIN = "https://gen-lang-client-0529075523.firebaseapp.com";
const HOP_BY_HOP_HEADERS = [
  "host",
  "connection",
  "keep-alive",
  "proxy-authenticate",
  "proxy-authorization",
  "te",
  "trailers",
  "transfer-encoding",
  "upgrade",
  "content-length",
  "cf-connecting-ip",
  "cf-ipcountry",
  "cf-ray",
  "cf-visitor",
  "cf-ew-via",
  "x-forwarded-host",
  "x-forwarded-proto",
  "x-forwarded-for",
  "x-real-ip"
];

export async function onRequest(context) {
  const { request } = context;
  const incomingUrl = new URL(request.url);
  const targetUrl = new URL(incomingUrl.pathname + incomingUrl.search, FIREBASE_AUTH_ORIGIN);

  const forwardHeaders = new Headers(request.headers);
  for (const name of HOP_BY_HOP_HEADERS) {
    forwardHeaders.delete(name);
  }
  forwardHeaders.set("Accept-Encoding", "identity");

  const method = request.method.toUpperCase();
  const hasBody = method !== "GET" && method !== "HEAD";

  try {
    const upstreamResponse = await fetch(targetUrl.toString(), {
      method,
      headers: forwardHeaders,
      body: hasBody ? request.body : undefined,
      redirect: "manual"
    });

    const responseHeaders = new Headers(upstreamResponse.headers);
    const location = responseHeaders.get("Location");
    if (location && location.startsWith(`${FIREBASE_AUTH_ORIGIN}/__/`)) {
      responseHeaders.set(
        "Location",
        `${incomingUrl.origin}${location.slice(FIREBASE_AUTH_ORIGIN.length)}`
      );
    }

    // Never cache auth handler responses, redirects, or init metadata
    responseHeaders.set("Cache-Control", "no-store, no-cache, must-revalidate");
    responseHeaders.set("X-Firebase-Auth-Proxy", "1");
    responseHeaders.delete("Content-Length");

    return new Response(upstreamResponse.body, {
      status: upstreamResponse.status,
      statusText: upstreamResponse.statusText,
      headers: responseHeaders
    });
  } catch (err) {
    return new Response(
      JSON.stringify({
        error: "firebase_auth_proxy_error",
        message: String(err && err.message ? err.message : err)
      }),
      {
        status: 502,
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          "Cache-Control": "no-store"
        }
      }
    );
  }
}
