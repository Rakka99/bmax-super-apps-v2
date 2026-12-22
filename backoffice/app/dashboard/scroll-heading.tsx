"use client";

import { Fragment, useEffect, useRef } from "react";
import gsap from "gsap";
import { ScrollTrigger } from "gsap/ScrollTrigger";

type HeadingTag = "h1" | "h2" | "h3";

type ScrollHeadingProps = {
  text: string;
  as?: HeadingTag;
  className?: string;
};

/**
 * Judul dipecah menjadi kata-kata. Setiap kata naik dari balik mask saat
 * heading masuk viewport, memberi efek reveal tanpa mengubah teks aksesibel.
 */
export function ScrollHeading({
  text,
  as: Tag = "h2",
  className,
}: ScrollHeadingProps) {
  const headingRef = useRef<HTMLHeadingElement>(null);

  useEffect(() => {
    const heading = headingRef.current;

    if (!heading) {
      return;
    }

    if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
      return;
    }

    gsap.registerPlugin(ScrollTrigger);

    const context = gsap.context(() => {
      const words = heading.querySelectorAll<HTMLElement>("[data-scroll-word]");

      if (!words.length) {
        return;
      }

      gsap.fromTo(
        words,
        { yPercent: 120, opacity: 0 },
        {
          yPercent: 0,
          opacity: 1,
          duration: 0.62,
          ease: "power3.out",
          stagger: 0.045,
          scrollTrigger: {
            trigger: heading,
            start: "top 88%",
            once: true,
          },
        },
      );
    }, heading);

    return () => context.revert();
  }, [text]);

  const words = text.trim().split(/\s+/).filter(Boolean);

  return (
    <Tag
      ref={headingRef}
      className={`scroll-heading${className ? ` ${className}` : ""}`}
      aria-label={text}
    >
      {words.map((word, index) => (
        <Fragment key={`${word}-${index}`}>
          <span className="scroll-word" aria-hidden="true">
            <span data-scroll-word>{word}</span>
          </span>
          {index < words.length - 1 ? " " : null}
        </Fragment>
      ))}
    </Tag>
  );
}
