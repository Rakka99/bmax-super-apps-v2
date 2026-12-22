"use client";

import * as React from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { UserPlus } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Field, FieldError, Input, Label, Select, Textarea } from "@/components/ui/input";
import { useToast } from "@/components/ui/toast";

const schema = z.object({
  name: z.string().min(3, "Nama minimal 3 karakter"),
  idpel: z.string().regex(/^\d{11}$/, "IDPEL harus 11 digit"),
  ulp: z.string().min(1, "Pilih ULP"),
  tariff: z.string().min(1, "Pilih tarif"),
  power: z.number().min(450, "Daya minimal 450 VA"),
  category: z.enum(["PREVENTIF", "KOREKTIF", "IRISAN"]),
  rbm: z.string().min(1, "RBM wajib diisi"),
  meterNo: z.string().min(1, "No meter wajib diisi"),
  gardu: z.string().min(1, "Gardu wajib diisi"),
  tiang: z.string().min(1, "Tiang wajib diisi"),
  address: z.string().min(8, "Alamat minimal 8 karakter"),
  phone: z.string().min(9, "Nomor telepon minimal 9 digit"),
});

type FormValues = z.infer<typeof schema>;

export function CustomerForm({ onSuccess }: { onSuccess?: () => void }) {
  const toast = useToast();
  const {
    register,
    handleSubmit,
    reset,
    formState: { errors, isSubmitting },
  } = useForm<FormValues>({
    resolver: zodResolver(schema),
    defaultValues: {
      name: "",
      idpel: "",
      ulp: "ULP Bandung",
      tariff: "R1",
      power: 1300,
      category: "PREVENTIF",
      rbm: "",
      meterNo: "",
      gardu: "",
      tiang: "",
      address: "",
      phone: "",
    },
  });

  function submit(values: FormValues) {
    toast({
      title: "Pelanggan demo ditambahkan",
      description: `${values.name} · ${values.idpel} · ${values.ulp}. Tidak ada data produksi yang diubah.`,
      tone: "success",
    });
    reset();
    onSuccess?.();
  }

  return (
    <form onSubmit={handleSubmit(submit)} className="space-y-3.5">
      <div className="grid gap-3 sm:grid-cols-2">
        <Field>
          <Label htmlFor="customer-name">Nama pelanggan</Label>
          <Input id="customer-name" placeholder="Nama lengkap" {...register("name")} />
          <FieldError>{errors.name?.message}</FieldError>
        </Field>
        <Field>
          <Label htmlFor="customer-idpel">IDPEL</Label>
          <Input id="customer-idpel" placeholder="11 digit" inputMode="numeric" {...register("idpel")} />
          <FieldError>{errors.idpel?.message}</FieldError>
        </Field>
        <Field>
          <Label htmlFor="customer-ulp">ULP</Label>
          <Select id="customer-ulp" {...register("ulp")}>
            {["ULP Bandung", "ULP Cimahi", "ULP Soreang", "ULP Padalarang", "ULP Lembang", "ULP Banjaran"].map((item) => <option key={item}>{item}</option>)}
          </Select>
          <FieldError>{errors.ulp?.message}</FieldError>
        </Field>
        <Field>
          <Label htmlFor="customer-tariff">Tarif</Label>
          <Select id="customer-tariff" {...register("tariff")}>
            {["R1", "R2", "B1", "B2", "S1"].map((item) => <option key={item}>{item}</option>)}
          </Select>
          <FieldError>{errors.tariff?.message}</FieldError>
        </Field>
        <Field>
          <Label htmlFor="customer-power">Daya (VA)</Label>
          <Input id="customer-power" type="number" {...register("power", { valueAsNumber: true })} />
          <FieldError>{errors.power?.message}</FieldError>
        </Field>
        <Field>
          <Label htmlFor="customer-category">Kategori</Label>
          <Select id="customer-category" {...register("category")}>
            <option value="PREVENTIF">Preventif</option>
            <option value="KOREKTIF">Korektif</option>
            <option value="IRISAN">Irisan</option>
          </Select>
          <FieldError>{errors.category?.message}</FieldError>
        </Field>
        <Field>
          <Label htmlFor="customer-rbm">RBM</Label>
          <Input id="customer-rbm" placeholder="RBM-101" {...register("rbm")} />
          <FieldError>{errors.rbm?.message}</FieldError>
        </Field>
        <Field>
          <Label htmlFor="customer-meter">No Meter</Label>
          <Input id="customer-meter" placeholder="MTR-900000" {...register("meterNo")} />
          <FieldError>{errors.meterNo?.message}</FieldError>
        </Field>
        <Field>
          <Label htmlFor="customer-gardu">Gardu</Label>
          <Input id="customer-gardu" placeholder="GD-10" {...register("gardu")} />
          <FieldError>{errors.gardu?.message}</FieldError>
        </Field>
        <Field>
          <Label htmlFor="customer-tiang">Tiang</Label>
          <Input id="customer-tiang" placeholder="TY-100" {...register("tiang")} />
          <FieldError>{errors.tiang?.message}</FieldError>
        </Field>
      </div>
      <Field>
        <Label htmlFor="customer-address">Alamat</Label>
        <Textarea id="customer-address" placeholder="Alamat lengkap pelanggan" {...register("address")} />
        <FieldError>{errors.address?.message}</FieldError>
      </Field>
      <Field>
        <Label htmlFor="customer-phone">Nomor telepon</Label>
        <Input id="customer-phone" placeholder="08xxxxxxxxxx" {...register("phone")} />
        <FieldError>{errors.phone?.message}</FieldError>
      </Field>
      <div className="flex justify-end gap-2 border-t border-[color:var(--border)] pt-3">
        <Button type="submit" loading={isSubmitting}><UserPlus className="h-4 w-4" /> Simpan pelanggan demo</Button>
      </div>
    </form>
  );
}
