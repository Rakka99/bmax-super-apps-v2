"use client";

import type { ReactNode } from "react";
import { motion } from "motion/react";

const EASE = [0.22, 1, 0.36, 1] as const;

type RevealProps = {
  children: ReactNode;
  className?: string;
  delay?: number;
};

const revealTransition = (delay: number) => ({
  duration: 0.5,
  ease: EASE,
  delay,
});

const hoverSpring = {
  type: "spring" as const,
  stiffness: 320,
  damping: 26,
  mass: 0.7,
};

export function MotionCard({ children, className, delay = 0 }: RevealProps) {
  return (
    <motion.article
      className={className}
      initial={false}
      whileInView={{ opacity: [0, 1], y: [20, 0] }}
      viewport={{ once: true, amount: 0.18 }}
      transition={revealTransition(delay)}
      whileHover={{ y: -4, transition: hoverSpring }}
    >
      {children}
    </motion.article>
  );
}

export function MotionMoneyCard({ children, className, delay = 0 }: RevealProps) {
  return (
    <motion.div
      className={className}
      initial={false}
      whileInView={{ opacity: [0, 1], y: [16, 0] }}
      viewport={{ once: true, amount: 0.2 }}
      transition={revealTransition(delay)}
      whileHover={{ y: -3, transition: hoverSpring }}
    >
      {children}
    </motion.div>
  );
}

export function MotionPanel({ children, className, delay = 0 }: RevealProps) {
  return (
    <motion.section
      className={className}
      initial={false}
      whileInView={{ opacity: [0, 1], y: [22, 0] }}
      viewport={{ once: true, amount: 0.1 }}
      transition={revealTransition(delay)}
    >
      {children}
    </motion.section>
  );
}
