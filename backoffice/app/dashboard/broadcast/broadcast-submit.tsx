"use client";

import { useFormStatus } from "react-dom";

export function BroadcastSubmitButton() {
  const { pending } = useFormStatus();

  return (
    <button
      className="button button-primary broadcast-submit"
      type="submit"
      disabled={pending}
      onClick={(event) => {
        if (
          !window.confirm(
            "Kirim broadcast ini sekarang? Pesan akan langsung masuk ke inbox biller penerima.",
          )
        ) {
          event.preventDefault();
        }
      }}
    >
      {pending ? (
        <>
          <span className="button-spinner" aria-hidden="true" />
          Mengirim…
        </>
      ) : (
        "Kirim broadcast"
      )}
    </button>
  );
}
