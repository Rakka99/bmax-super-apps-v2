import Image from "next/image";
import logo from "./brand-logo.png";

/**
 * Logo sidebar memakai ikon launcher Android BMAX. Ring SVG dianimasikan
 * mengelilingi perimeter tanpa memutar gambar logo.
 */
export function BrandLogo() {
  return (
    <span className="brand-mark brand-mark-logo" aria-hidden="true">
      <svg
        className="brand-logo-ring"
        viewBox="0 0 48 48"
        fill="none"
        aria-hidden="true"
      >
        <rect
          className="brand-logo-ring-track"
          x="1"
          y="1"
          width="46"
          height="46"
          rx="12"
        />
        <rect
          className="brand-logo-ring-orbit"
          x="1"
          y="1"
          width="46"
          height="46"
          rx="12"
          pathLength={100}
        />
      </svg>
      <Image
        className="brand-logo-img"
        src={logo}
        alt=""
        width={44}
        height={44}
        sizes="44px"
        priority
        unoptimized
      />
    </span>
  );
}
