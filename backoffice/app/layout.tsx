import type { Metadata } from "next";
import { SmoothScroll } from "./dashboard/smooth-scroll";
import { CountUpScope } from "./count-up-scope";
import "./globals.css";
import "./jarvis.css";
import "./theme-electric.css";
import "./theme-grid.css";

export const metadata: Metadata = {
  title: "BMAX SuperApps · Backoffice",
  description: "Backoffice operasional BMAX SuperApps di bmax.web.id",
};

export default function RootLayout({
  children,
}: Readonly<{ children: React.ReactNode }>) {
  return (
    <html lang="id" data-theme="electric" suppressHydrationWarning>
      <body>
        <SmoothScroll>{children}</SmoothScroll>
        <CountUpScope />
      </body>
    </html>
  );
}
