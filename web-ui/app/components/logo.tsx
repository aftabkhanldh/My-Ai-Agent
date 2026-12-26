import type { ComponentPropsWithRef } from "react";

// Uses the exact RUAK AGENT R logo asset (never redrawn) instead of the upstream rabbit SVG.
export default function Logo({ className, alt = "RUAK AGENT", ...props }: ComponentPropsWithRef<"img">) {
  const combinedClass = ["rounded-2xl object-cover", className].filter(Boolean).join(" ");
  return (
    <img
      src="/ruak-logo.png"
      alt={alt}
      width={64}
      height={64}
      className={combinedClass}
      {...props}
    />
  );
}
