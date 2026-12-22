"use client";

import * as React from "react";
import { Button, type ButtonProps } from "@/components/ui/button";
import { useToast } from "@/components/ui/toast";

export function DemoButton({
  children,
  message,
  title,
  tone = "info",
  ...props
}: ButtonProps & {
  message: string;
  title?: string;
  tone?: "success" | "warning" | "danger" | "info";
}) {
  const toast = useToast();
  return (
    <Button
      {...props}
      onClick={(event) => {
        props.onClick?.(event);
        toast({ title: title ?? "Aksi demo", description: message, tone });
      }}
    >
      {children}
    </Button>
  );
}
