"use client";

import * as React from "react";
import {
  flexRender,
  getCoreRowModel,
  getFilteredRowModel,
  getPaginationRowModel,
  getSortedRowModel,
  useReactTable,
  type ColumnDef,
  type SortingState,
} from "@tanstack/react-table";
import { ArrowDown, ArrowUp, ArrowUpDown, ChevronLeft, ChevronRight, Search } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input, Select } from "@/components/ui/input";
import { cn } from "@/lib/utils";

type DataTableProps<T> = {
  data: T[];
  columns: ColumnDef<T, any>[];
  searchPlaceholder?: string;
  toolbar?: React.ReactNode;
  pageSize?: number;
  emptyMessage?: string;
  mobileCard?: (row: T) => React.ReactNode;
  className?: string;
  hideSearch?: boolean;
};

export function DataTable<T>({
  data,
  columns,
  searchPlaceholder = "Cari data...",
  toolbar,
  pageSize = 8,
  emptyMessage = "Tidak ada data yang cocok.",
  mobileCard,
  className,
  hideSearch = false,
}: DataTableProps<T>) {
  const [sorting, setSorting] = React.useState<SortingState>([]);
  const [globalFilter, setGlobalFilter] = React.useState("");
  const [pagination, setPagination] = React.useState({ pageIndex: 0, pageSize });

  const table = useReactTable({
    data,
    columns,
    state: { sorting, globalFilter, pagination },
    onSortingChange: setSorting,
    onGlobalFilterChange: (value) => {
      setGlobalFilter(value);
      setPagination((current) => ({ ...current, pageIndex: 0 }));
    },
    onPaginationChange: setPagination,
    getCoreRowModel: getCoreRowModel(),
    getSortedRowModel: getSortedRowModel(),
    getFilteredRowModel: getFilteredRowModel(),
    getPaginationRowModel: getPaginationRowModel(),
    globalFilterFn: "includesString",
  });

  const rows = table.getRowModel().rows;

  return (
    <div className={cn("space-y-3", className)}>
      <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
        {hideSearch ? <div /> : (
          <div className="relative w-full sm:max-w-xs">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-[color:var(--muted-2)]" />
            <Input value={globalFilter} onChange={(event) => setGlobalFilter(event.target.value)} placeholder={searchPlaceholder} className="h-9 pl-9 text-xs" />
          </div>
        )}
        <div className="flex flex-wrap items-center gap-2">
          {toolbar}
          <span className="text-[10px] font-medium text-[color:var(--muted-2)]">{table.getFilteredRowModel().rows.length} data</span>
        </div>
      </div>

      <div className="hidden overflow-hidden rounded-xl border border-[color:var(--border)] bg-white/55 md:block">
        <div className="scroll-thin overflow-x-auto">
          <table className="w-full min-w-[720px] border-collapse text-left">
            <thead>
              {table.getHeaderGroups().map((headerGroup) => (
                <tr key={headerGroup.id} className="border-b border-[color:var(--border)] bg-[var(--surface-soft)]">
                  {headerGroup.headers.map((header) => (
                    <th key={header.id} className="whitespace-nowrap px-3.5 py-2.5 text-[10px] font-bold uppercase tracking-[0.1em] text-[color:var(--muted-2)]">
                      {header.isPlaceholder ? null : (
                        <button
                          type="button"
                          onClick={header.column.getToggleSortingHandler()}
                          className={cn("inline-flex items-center gap-1", header.column.getCanSort() && "hover:text-[color:var(--primary-strong)]")}
                        >
                          {flexRender(header.column.columnDef.header, header.getContext())}
                          {header.column.getCanSort() ? (
                            header.column.getIsSorted() === "asc" ? <ArrowUp className="h-3 w-3" /> : header.column.getIsSorted() === "desc" ? <ArrowDown className="h-3 w-3" /> : <ArrowUpDown className="h-3 w-3 opacity-40" />
                          ) : null}
                        </button>
                      )}
                    </th>
                  ))}
                </tr>
              ))}
            </thead>
            <tbody>
              {rows.length === 0 ? (
                <tr>
                  <td colSpan={columns.length} className="px-4 py-10 text-center text-xs text-[color:var(--muted-2)]">{emptyMessage}</td>
                </tr>
              ) : rows.map((row) => (
                <tr key={row.id} className="border-b border-[color:var(--border-soft)] transition last:border-0 hover:bg-[var(--surface-soft)]">
                  {row.getVisibleCells().map((cell) => (
                    <td key={cell.id} className="px-3.5 py-2.5 text-xs text-[color:var(--text-soft)]">
                      {flexRender(cell.column.columnDef.cell, cell.getContext())}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>

      <div className="space-y-2 md:hidden">
        {rows.length === 0 ? (
          <div className="rounded-xl border border-dashed border-[color:var(--border-strong)] bg-white/50 px-4 py-8 text-center text-xs text-[color:var(--muted-2)]">{emptyMessage}</div>
        ) : rows.map((row) => (
          <div key={row.id} className="rounded-xl border border-[color:var(--border)] bg-white/70 p-3.5 shadow-sm">
            {mobileCard ? mobileCard(row.original) : (
              <div className="grid grid-cols-2 gap-2">
                {row.getVisibleCells().map((cell) => (
                  <div key={cell.id} className="min-w-0">
                    <p className="text-[9px] font-bold uppercase tracking-wide text-[color:var(--muted-3)]">{typeof cell.column.columnDef.header === "string" ? cell.column.columnDef.header : cell.column.id}</p>
                    <div className="mt-0.5 truncate text-xs text-[color:var(--text-soft)]">{flexRender(cell.column.columnDef.cell, cell.getContext())}</div>
                  </div>
                ))}
              </div>
            )}
          </div>
        ))}
      </div>

      <div className="flex flex-col gap-2 border-t border-[color:var(--border)] pt-3 sm:flex-row sm:items-center sm:justify-between">
        <div className="flex items-center gap-2 text-[10px] text-[color:var(--muted-2)]">
          <span>Baris</span>
          <Select value={table.getState().pagination.pageSize} onChange={(event) => table.setPageSize(Number(event.target.value))} className="h-7 w-[68px] rounded-lg text-[10px]">
            {[8, 12, 20, 50].map((size) => <option key={size} value={size}>{size}</option>)}
          </Select>
          <span>dari {table.getFilteredRowModel().rows.length}</span>
        </div>
        <div className="flex items-center gap-1.5">
          <Button type="button" variant="secondary" size="sm" onClick={() => table.previousPage()} disabled={!table.getCanPreviousPage()}>
            <ChevronLeft className="h-3.5 w-3.5" /> Sebelumnya
          </Button>
          <span className="px-1 text-[10px] font-semibold text-[color:var(--muted)]">{table.getState().pagination.pageIndex + 1} / {Math.max(1, table.getPageCount())}</span>
          <Button type="button" variant="secondary" size="sm" onClick={() => table.nextPage()} disabled={!table.getCanNextPage()}>
            Berikutnya <ChevronRight className="h-3.5 w-3.5" />
          </Button>
        </div>
      </div>
    </div>
  );
}
