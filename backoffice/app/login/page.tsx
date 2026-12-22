import { BrandLogo } from "../dashboard/brand-logo";
import { loginAction } from "./actions";
import { LoginSubmitButton } from "./submit-button";

const ERROR_MESSAGES: Record<string, string> = {
  missing_fields: "Email dan password wajib diisi.",
  invalid_credentials: "Email atau password tidak sesuai.",
  forbidden: "Akun ini tidak memiliki akses backoffice.",
};

interface LoginPageProps {
  searchParams: Promise<{ error?: string | string[] }>;
}

export default async function LoginPage({ searchParams }: LoginPageProps) {
  const params = await searchParams;
  const errorCode = typeof params.error === "string" ? params.error : "";
  const errorMessage = ERROR_MESSAGES[errorCode];

  return (
    <main className="login-page">
      <div className="login-electric-field" aria-hidden="true">
        <span className="login-glow login-glow-1" />
        <span className="login-glow login-glow-2" />
        <span className="login-bolt login-bolt-1" />
        <span className="login-bolt login-bolt-2" />
        <span className="login-bolt login-bolt-3" />
      </div>

      <section className="login-brand-panel">
        <div className="brand-lockup login-brand-lockup">
          <BrandLogo />
          <div>
            <p className="brand-name">BMAX</p>
            <p className="brand-subtitle">Super Apps · Backoffice</p>
          </div>
        </div>

        <div className="login-intro">
          <p className="login-kicker">PLN Electricity Services · Backoffice</p>
          <h1
            className="login-hero-title"
            aria-label="Bmax Super Apps Biller Monitoring Analytics Xperience"
          >
            <span className="login-hero-brand">Bmax Super Apps</span>
            <span className="login-hero-line">Biller Monitoring</span>
            <span className="login-hero-line login-heading-accent">
              Analytics Xperience
            </span>
          </h1>
        </div>

        <p className="login-brand-foot">
          Secure access · Real-time operations
        </p>
      </section>

      <section className="login-form-panel">
        <div className="login-card">
          <div className="login-card-heading">
            <p className="eyebrow">Akses internal</p>
            <h2>Masuk ke backoffice</h2>
            <p>Gunakan akun staff yang sudah aktif.</p>
          </div>

          {errorMessage ? (
            <p className="error-banner" role="alert">
              {errorMessage}
            </p>
          ) : null}

          <form action={loginAction} className="login-form">
            <label className="field">
              <span>Email</span>
              <input
                name="email"
                type="email"
                autoComplete="username"
                placeholder="nama@bmax.web.id"
                required
              />
            </label>

            <label className="field">
              <span>Password</span>
              <input
                name="password"
                type="password"
                autoComplete="current-password"
                placeholder="Masukkan password"
                required
              />
            </label>

            <LoginSubmitButton />
          </form>

          <p className="login-footer">
            BMAX SuperApps · Backoffice v0.2 · bmax.web.id
          </p>
        </div>
      </section>
    </main>
  );
}
