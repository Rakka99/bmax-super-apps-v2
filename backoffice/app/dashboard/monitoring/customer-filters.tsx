import { SmartFilter } from "../ui";

export type MonitoringArea = {
  value: string;
  label: string;
};

export function MonitoringCustomerFilters({
  areas,
  initial,
}: {
  areas: MonitoringArea[];
  initial: {
    period: string;
    wilayah: string;
  };
}) {
  return (
    <SmartFilter
      action="/dashboard/monitoring"
      search={false}
      resetHref="/dashboard/monitoring"
      resetLabel="Terbaru"
      submitLabel="Tampilkan"
      ariaLabel="Filter monitoring"
      primary={
        <>
          <label className="field filter-field">
            <span>Periode</span>
            <input type="month" name="period" defaultValue={initial.period} />
          </label>
          <label className="field select-field monitor-wilayah-field">
            <span>Wilayah</span>
            <select name="wilayah" defaultValue={initial.wilayah}>
              <option value="">Semua wilayah</option>
              {areas.map((area) => (
                <option key={area.value} value={area.value}>
                  {area.label}
                </option>
              ))}
            </select>
          </label>
        </>
      }
    />
  );
}
