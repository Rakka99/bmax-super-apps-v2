"use client";

import { useFormStatus } from "react-dom";

export function LoginSubmitButton() {
  const { pending } = useFormStatus();

  return (
    <button
      className="button button-primary button-block login-submit"
      type="submit"
      disabled={pending}
      aria-disabled={pending}
    >
      {pending ? (
        <>
          <span className="button-spinner" aria-hidden="true" />
          Memeriksa akun…
        </>
      ) : (
        "Masuk ke backoffice"
      )}
    </button>
  );
}
