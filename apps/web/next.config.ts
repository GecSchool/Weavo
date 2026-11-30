import type { NextConfig } from "next";
import { PHASE_DEVELOPMENT_SERVER } from "next/constants";

export default function nextConfig(phase: string): NextConfig {
  if (phase !== PHASE_DEVELOPMENT_SERVER) return {};

  const mockOrigin = process.env.WEAVO_MOCK_API_ORIGIN;
  return {
    devIndicators: false,
    async rewrites() {
      return [
        {
          source: "/auth/v1/:path*",
          destination: `${mockOrigin ?? "http://localhost:8081"}/auth/v1/:path*`,
        },
        {
          source: "/control/v1/:path*",
          destination: `${mockOrigin ?? "http://localhost:8082"}/control/v1/:path*`,
        },
        {
          source: "/api/projects/:path*",
          destination: `${mockOrigin ?? "http://localhost:8083"}/api/projects/:path*`,
        },
      ];
    },
  };
}
