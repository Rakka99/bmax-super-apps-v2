export const THEME_IDS = ["v63", "v64", "electric"] as const;
export type Theme = (typeof THEME_IDS)[number];

export const DEFAULT_THEME: Theme = "v63";

export const THEMES: Record<
  Theme,
  { name: string; short: string; description: string; swatches: string[] }
> = {
  v63: {
    name: "V63 Warm Burgundy",
    short: "V63",
    description: "Frosted glass hangat, burgundy, peach, dan coral. Premium editorial dashboard.",
    swatches: ["#2b141b", "#8f2f3f", "#d97957", "#f7ede6"],
  },
  v64: {
    name: "V64 Violet Light",
    short: "V64",
    description: "Light mode bersih dengan aksen ungu, magenta, dan oranye. Topbar pill dan kartu putih.",
    swatches: ["#111018", "#7c3aed", "#d946ef", "#f59e0b"],
  },
  electric: {
    name: "Electric Blue",
    short: "Blue",
    description: "Tema awal BMAX: electric blue glass, cyan, ice blue, dan navy.",
    swatches: ["#071a33", "#1d6ff2", "#08a9e8", "#eef7ff"],
  },
};

export function isTheme(value: unknown): value is Theme {
  return typeof value === "string" && (THEME_IDS as readonly string[]).includes(value);
}
