import type { NextConfig } from "next";

// The browser calls /api/... on the web app itself and Next.js forwards it to the Spring Boot core,
// and /agent/... to the Python agent service. That way there is no CORS setup and neither is exposed directly.
const coreUrl = process.env.CORE_URL ?? "http://localhost:8080";
const agentsUrl = process.env.AGENTS_URL ?? "http://localhost:8000";

const nextConfig: NextConfig = {
  output: "standalone",
  // Reading a receipt photo can take the AI up to 40 seconds; the forwarding would give up at 30 by default
  experimental: { proxyTimeout: 60_000 },
  // The /connect page must never be shown inside another site's frame (someone could trick a tap on Allow)
  async headers() {
    return [{ source: "/connect", headers: [{ key: "X-Frame-Options", value: "DENY" },
      { key: "Content-Security-Policy", value: "frame-ancestors 'none'" }] }];
  },
  async rewrites() {
    return [
      { source: "/api/:path*", destination: `${coreUrl}/api/:path*` },
      { source: "/agent/:path*", destination: `${agentsUrl}/:path*` },
      // The demo family for Claude and ChatGPT (read-only MCP server in the agent service, agents/app/mcp_demo.py)
      { source: "/mcp", destination: `${agentsUrl}/mcp` },
      // Claude and ChatGPT for signed-in members (agents/app/mcp_family.py); the core is the OAuth server
      { source: "/family/mcp", destination: `${agentsUrl}/family/mcp` },
      { source: "/.well-known/oauth-protected-resource/:path*", destination: `${agentsUrl}/.well-known/oauth-protected-resource/:path*` },
      { source: "/.well-known/oauth-authorization-server", destination: `${coreUrl}/.well-known/oauth-authorization-server` },
      { source: "/.well-known/openid-configuration", destination: `${coreUrl}/.well-known/openid-configuration` },
    ];
  },
};

export default nextConfig;
