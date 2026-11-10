import type { NextConfig } from "next";

const nextConfig: NextConfig = {
  // 研究可能持续数分钟；ask 响应丢失时，也可通过状态轮询找回结果。
  experimental: { proxyTimeout: 600_000 },
  async rewrites() {
    const backend = (process.env.RESEARCH_API_URL ?? "http://127.0.0.1:8080")
      .replace(/\/$/, "");
    return [{ source: "/api/research/:path*", destination: `${backend}/research/:path*` }];
  },
};

export default nextConfig;
