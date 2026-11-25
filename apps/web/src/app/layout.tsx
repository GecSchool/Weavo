import "@fontsource/inter/400.css";
import "@fontsource/inter/500.css";
import "@fontsource/inter/600.css";
import "@fontsource/inter/700.css";
import "@fontsource/geist-mono/latin-400.css";
import type { Metadata } from "next";
import { AppProviders } from "./AppProviders";
import { TooltipProvider } from "@/shared/components/ui/Tooltip";
import "./globals.css";

export const metadata: Metadata = {
  title: "Weavo",
  description: "Web data integration and automatic API generation",
};

export default function RootLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  return (
    <html lang="en">
      <body>
        <AppProviders>
          <TooltipProvider>{children}</TooltipProvider>
        </AppProviders>
      </body>
    </html>
  );
}
