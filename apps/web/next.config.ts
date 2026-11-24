import type { NextConfig } from "next";
import { PHASE_DEVELOPMENT_SERVER } from "next/constants";

export default function nextConfig(phase: string): NextConfig {
  if (phase !== PHASE_DEVELOPMENT_SERVER) return {};

  return {
    async rewrites() {
      return [
        {
          source: "/auth/v1/:path*",
          destination: "http://localhost:8081/auth/v1/:path*",
        },
        {
          source: "/control/v1/:path*",
          destination: "http://localhost:8082/control/v1/:path*",
        },
        {
          source: "/api/projects/:path*",
          destination: "http://localhost:8083/api/projects/:path*",
        },
      ];
    },
  };
}
