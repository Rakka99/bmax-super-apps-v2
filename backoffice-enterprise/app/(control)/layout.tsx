import { requireSession } from "@/lib/session";
import { navFor } from "@/lib/nav";
import { AppShell } from "@/components/layout/app-shell";
import { ModeProvider } from "@/components/layout/mode-provider";
import { SessionProvider } from "@/components/layout/session-provider";
import { Splash } from "@/components/layout/splash";
import { ToastProvider } from "@/components/ui/toast";

export default async function ControlLayout({ children }: { children: React.ReactNode }) {
  const session = await requireSession();
  const groups = navFor(session.role);

  return (
    <ModeProvider>
      <SessionProvider session={session}>
        <ToastProvider>
          <Splash />
          <AppShell session={session} groups={groups}>
            {children}
          </AppShell>
        </ToastProvider>
      </SessionProvider>
    </ModeProvider>
  );
}
