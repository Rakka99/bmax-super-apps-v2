import type {
  ActivityItem,
  AuditEntry,
  Biller,
  Billing,
  Container,
  Customer,
  DbTable,
  GpsBiller,
  GpsPoint,
  Incident,
  Invoice,
  LogEntry,
  NotificationItem,
  Payment,
  PrintHistory,
  QueueItem,
  RegionMetric,
  SlowQuery,
  SyncJob,
  UserRow,
  Worker,
} from "./types";
import { pick, seededRandom } from "./utils";

export const DEMO_PERIOD = "202612";
export const DEMO_PERIOD_LABEL = "Desember 2026";
export const DEMO_DATE = new Date("2026-12-06T14:30:00+07:00");

const random = seededRandom(20261206);

function isoAgo(minutes: number) {
  return new Date(DEMO_DATE.getTime() - minutes * 60000).toISOString();
}

function id(prefix: string, index: number) {
  return `${prefix}-${String(index).padStart(4, "0")}`;
}

const ULPS = [
  "ULP Bandung",
  "ULP Cimahi",
  "ULP Soreang",
  "ULP Padalarang",
  "ULP Lembang",
  "ULP Banjaran",
] as const;

const FIRST_NAMES = [
  "Ahmad",
  "Budi",
  "Citra",
  "Dedi",
  "Eka",
  "Fajar",
  "Gita",
  "Hendra",
  "Indah",
  "Joko",
  "Kartika",
  "Lukman",
  "Maya",
  "Nanda",
  "Oki",
  "Putri",
  "Rahmat",
  "Siti",
  "Taufik",
  "Umar",
  "Vina",
  "Wahyu",
  "Yani",
  "Zaki",
] as const;

const LAST_NAMES = [
  "Kurniawan",
  "Saputra",
  "Wijaya",
  "Pratama",
  "Hidayat",
  "Nugroho",
  "Santoso",
  "Maulana",
  "Permata",
  "Firdaus",
  "Ramadhan",
  "Setiawan",
  "Anggraeni",
  "Purnama",
  "Suryana",
] as const;

const STREETS = [
  "Jl. Merdeka",
  "Jl. Asia Afrika",
  "Jl. Braga",
  "Jl. Dago",
  "Jl. Riau",
  "Jl. Cihampelas",
  "Jl. Pasteur",
  "Jl. Soekarno-Hatta",
  "Jl. Kopo",
  "Jl. Setiabudi",
] as const;

const TARIFFS = ["R1", "R2", "B1", "B2", "S1"] as const;
const CATEGORIES = ["PREVENTIF", "KOREKTIF", "IRISAN"] as const;

function personName(index: number) {
  const first = FIRST_NAMES[index % FIRST_NAMES.length]!;
  const last = LAST_NAMES[(index * 3 + 1) % LAST_NAMES.length]!;
  return `${first} ${last}`;
}

function phone(index: number) {
  return `08${String(1200000000 + index * 7919).slice(0, 10)}`;
}

function idpel(index: number) {
  return `52${String(11000000000 + index * 137).slice(0, 9)}`;
}

function coordinate(index: number) {
  const lat = -6.95 + random() * 0.34;
  const lng = 107.55 + random() * 0.35;
  return { lat: Number(lat.toFixed(5)), lng: Number(lng.toFixed(5)) };
}

export const customers: Customer[] = Array.from({ length: 48 }, (_, index) => {
  const category = CATEGORIES[index % CATEGORIES.length]!;
  const coords = coordinate(index);
  return {
    id: id("cust", index),
    idpel: idpel(index),
    name: personName(index),
    ulp: ULPS[index % ULPS.length]!,
    tariff: TARIFFS[index % TARIFFS.length]!,
    power: [900, 1300, 2200, 3500, 6600][index % 5]!,
    category,
    status: index % 11 === 0 ? "NONAKTIF" : "AKTIF",
    bill: 145000 + (index % 12) * 38500,
    address: `${STREETS[index % STREETS.length]} No. ${12 + index * 3}, ${ULPS[index % ULPS.length]!.replace("ULP ", "")}`,
    phone: phone(index),
    rbm: `RBM-${String(101 + (index % 40))}`,
    meterNo: `MTR-${String(900000 + index * 731)}`,
    gardu: `GD-${String(10 + (index % 24))}`,
    tiang: `TY-${String(100 + index * 3)}`,
    ...coords,
  };
});

export const billers: Biller[] = Array.from({ length: 24 }, (_, index) => {
  const paid = 120 + Math.floor(random() * 480);
  const unpaid = 12 + Math.floor(random() * 90);
  return {
    id: id("biller", index),
    name: personName(index + 5),
    username: `${FIRST_NAMES[index % FIRST_NAMES.length]!.toLowerCase()}.${String(index + 1).padStart(2, "0")}`,
    code: `BLR-${String(101 + index)}`,
    ulp: ULPS[index % ULPS.length]!,
    customers: paid + unpaid,
    paid,
    unpaid,
    collectionRate: Number(((paid / (paid + unpaid)) * 100).toFixed(1)),
    status:
      index % 9 === 0
        ? "PERLU TINDAKAN"
        : index % 4 === 0
          ? "OFFLINE"
          : "ONLINE",
    lastActive: isoAgo(2 + index * 7),
  };
});

export const billings: Billing[] = Array.from({ length: 60 }, (_, index) => {
  const customer = customers[index % customers.length]!;
  const category = CATEGORIES[index % CATEGORIES.length]!;
  const amount = 145000 + (index % 15) * 27500;
  const admin = 2500 + (index % 4) * 500;
  return {
    id: id("bill", index),
    idpel: customer.idpel,
    customer: customer.name,
    period: index % 9 === 0 ? "202611" : DEMO_PERIOD,
    category,
    status: index % 3 === 0 ? "UNPAID" : "PAID",
    amount,
    admin,
    rptag: amount - admin,
    biller: billers[index % billers.length]!.name,
    rbm: customer.rbm,
    dueDate: `2026-12-${String(10 + (index % 18)).padStart(2, "0")}`,
  };
});

export const invoices: Invoice[] = Array.from({ length: 30 }, (_, index) => {
  const billing = billings[index % billings.length]!;
  return {
    id: id("inv", index),
    invoiceNo: `INV/2026/12/${String(1200 + index)}`,
    idpel: billing.idpel,
    customer: billing.customer,
    period: DEMO_PERIOD,
    amount: billing.amount,
    status: index % 7 === 0 ? "VOID" : index % 3 === 0 ? "UNPAID" : "PAID",
    method: ["Virtual Account", "QRIS", "Tunai", "Transfer"][index % 4]!,
    issuedAt: isoAgo(30 + index * 47),
  };
});

export const payments: Payment[] = Array.from({ length: 30 }, (_, index) => {
  const invoice = invoices[index % invoices.length]!;
  return {
    id: id("pay", index),
    reference: `PAY-${String(880100 + index)}`,
    invoiceNo: invoice.invoiceNo,
    customer: invoice.customer,
    amount: invoice.amount,
    method: ["QRIS", "Virtual Account", "Tunai", "Transfer"][index % 4]!,
    status: index % 8 === 0 ? "FAILED" : index % 5 === 0 ? "PENDING" : "SETTLED",
    paidAt: isoAgo(20 + index * 33),
  };
});

export const printHistory: PrintHistory[] = Array.from(
  { length: 36 },
  (_, index) => {
    const invoice = invoices[index % invoices.length]!;
    return {
      id: id("print", index),
      invoiceNo: invoice.invoiceNo,
      customer: invoice.customer,
      biller: billers[index % billers.length]!.name,
      printedAt: isoAgo(5 + index * 19),
      status:
        index % 9 === 0
          ? "GAGAL"
          : index % 4 === 0
            ? "MONITORING"
            : "BERHASIL",
      copies: 1 + (index % 3),
    };
  },
);

export const syncJobs: SyncJob[] = Array.from({ length: 30 }, (_, index) => {
  const biller = billers[index % billers.length]!;
  const status =
    index % 11 === 0
      ? "FAILED"
      : index % 5 === 0
        ? "RETRY"
        : index % 7 === 0
          ? "PENDING"
          : "SUCCESS";
  return {
    id: id("sync", index),
    jobId: `JOB-${String(240600 + index)}`,
    username: biller.username,
    type: (["INQUIRY", "BILLING", "CUSTOMER"] as const)[index % 3]!,
    status,
    attempts: status === "SUCCESS" ? 1 : 1 + (index % 4),
    latency: 180 + (index % 12) * 95,
    updatedAt: isoAgo(1 + index * 3),
    message:
      status === "FAILED"
        ? "Pitucode timeout setelah 3 percobaan"
        : status === "RETRY"
          ? "Menunggu backoff berikutnya"
          : "Sinkronisasi selesai",
  };
});

export const queueItems: QueueItem[] = Array.from({ length: 24 }, (_, index) => ({
  id: id("queue", index),
  jobId: `JOB-${String(240700 + index)}`,
  queue: index % 7 === 0 ? "DEAD" : index % 4 === 0 ? "RETRY" : "INQUIRY",
  username: billers[index % billers.length]!.username,
  priority: (["HIGH", "NORMAL", "LOW"] as const)[index % 3]!,
  attempts: 1 + (index % 5),
  nextRun: isoAgo(-(index + 1) * 4),
  status: index % 6 === 0 ? "FAILED" : index % 3 === 0 ? "RUNNING" : "WAITING",
}));

export const dbTables: DbTable[] = [
  { name: "customers", rows: 145756, sizeMb: 842, indexes: 9, bloat: 2.1, lastVacuum: isoAgo(320) },
  { name: "billings", rows: 189124, sizeMb: 1320, indexes: 12, bloat: 3.8, lastVacuum: isoAgo(410) },
  { name: "billers", rows: 106, sizeMb: 1.8, indexes: 4, bloat: 0.4, lastVacuum: isoAgo(180) },
  { name: "profiles", rows: 214, sizeMb: 2.4, indexes: 5, bloat: 0.7, lastVacuum: isoAgo(240) },
  { name: "invoices", rows: 87043, sizeMb: 610, indexes: 8, bloat: 1.9, lastVacuum: isoAgo(300) },
  { name: "payments", rows: 77250, sizeMb: 486, indexes: 7, bloat: 1.2, lastVacuum: isoAgo(270) },
  { name: "sync_jobs", rows: 24810, sizeMb: 214, indexes: 6, bloat: 5.4, lastVacuum: isoAgo(520) },
  { name: "pitu_sync_retry_queue", rows: 1284, sizeMb: 36, indexes: 4, bloat: 8.1, lastVacuum: isoAgo(760) },
  { name: "pitu_inquiry_audit", rows: 193420, sizeMb: 940, indexes: 7, bloat: 4.2, lastVacuum: isoAgo(600) },
  { name: "billing_master_staging", rows: 5420, sizeMb: 88, indexes: 3, bloat: 6.7, lastVacuum: isoAgo(690) },
];

export const slowQueries: SlowQuery[] = [
  { id: "q1", query: "SELECT ... FROM billings WHERE period = $1 AND status = $2", calls: 18420, meanMs: 182, totalMs: 3352440, table: "billings" },
  { id: "q2", query: "SELECT ... FROM customers WHERE ulp_id = $1 ORDER BY name", calls: 9430, meanMs: 96, totalMs: 905280, table: "customers" },
  { id: "q3", query: "UPDATE pitu_sync_retry_queue SET attempts = attempts + 1", calls: 3120, meanMs: 74, totalMs: 230880, table: "pitu_sync_retry_queue" },
  { id: "q4", query: "SELECT count(*) FROM pitu_inquiry_audit WHERE created_at > $1", calls: 2210, meanMs: 156, totalMs: 344760, table: "pitu_inquiry_audit" },
];

export const containers: Container[] = [
  { id: "c1", name: "bmax-postgres", image: "postgres:17-alpine", status: "RUNNING", cpu: 8.4, memoryMb: 1840, restarts: 0, uptime: "18d 4h" },
  { id: "c2", name: "bmax-redis", image: "redis:8-alpine", status: "RUNNING", cpu: 2.1, memoryMb: 224, restarts: 0, uptime: "18d 4h" },
  { id: "c3", name: "bmax-worker-inquiry", image: "bmax/worker:2.6.0", status: "RUNNING", cpu: 12.6, memoryMb: 512, restarts: 2, uptime: "4d 2h" },
  { id: "c4", name: "bmax-worker-retry", image: "bmax/worker:2.6.0", status: "RUNNING", cpu: 4.2, memoryMb: 286, restarts: 1, uptime: "4d 2h" },
  { id: "c5", name: "bmax-api", image: "bmax/api:2.6.0", status: "RUNNING", cpu: 6.8, memoryMb: 420, restarts: 0, uptime: "12d 6h" },
  { id: "c6", name: "bmax-backoffice", image: "bmax/backoffice:0.2.0", status: "RUNNING", cpu: 1.4, memoryMb: 168, restarts: 0, uptime: "6d 1h" },
  { id: "c7", name: "cloudflared", image: "cloudflare/cloudflared:latest", status: "RESTARTING", cpu: 0.4, memoryMb: 42, restarts: 7, uptime: "12m" },
];

export const workers: Worker[] = [
  { id: "w1", name: "Pitucode Inquiry Worker", status: "RUNNING", heartbeat: "2 dtk lalu", processed: 18420, failed: 84, queue: 42, latency: 412 },
  { id: "w2", name: "Billing Sync Worker", status: "RUNNING", heartbeat: "4 dtk lalu", processed: 9310, failed: 12, queue: 8, latency: 286 },
  { id: "w3", name: "Retry Worker", status: "DEGRADED", heartbeat: "38 dtk lalu", processed: 1284, failed: 186, queue: 174, latency: 1240 },
  { id: "w4", name: "Scheduler", status: "RUNNING", heartbeat: "1 dtk lalu", processed: 288, failed: 0, queue: 0, latency: 22 },
];

export const logs: LogEntry[] = Array.from({ length: 42 }, (_, index) => {
  const level =
    index % 13 === 0 ? "ERROR" : index % 5 === 0 ? "WARN" : index % 3 === 0 ? "DEBUG" : "INFO";
  const service = ["api", "worker-inquiry", "worker-retry", "postgres", "redis", "backoffice"][index % 6]!;
  return {
    id: id("log", index),
    timestamp: isoAgo(1 + index * 2),
    level,
    service,
    message:
      level === "ERROR"
        ? "Pitucode request timeout after 30000ms"
        : level === "WARN"
          ? "Redis memory usage above 70% soft limit"
          : level === "DEBUG"
            ? "Cache hit for inquiry key idpel:5211xxxxxxx"
            : "Request completed successfully",
    trace: `trc_${String(900000 + index)}`,
  };
});

export const incidents: Incident[] = Array.from({ length: 12 }, (_, index) => ({
  id: id("inc", index),
  code: `INC-2026-${String(120 + index)}`,
  title:
    ["Worker retry berhenti", "Redis memory tinggi", "Sinkronisasi Pitucode gagal", "Koneksi database lambat"][index % 4]!,
  severity: (["CRITICAL", "WARNING", "INFO", "WARNING"] as const)[index % 4]!,
  status: (["RESOLVED", "INVESTIGATING", "RESOLVED", "OPEN"] as const)[index % 4]!,
  requester: personName(index + 2),
  createdAt: isoAgo(60 + index * 240),
  result: index % 3 === 0 ? "Service direstart dan monitoring dilanjutkan" : "Menunggu verifikasi operator",
}));

export const auditEntries: AuditEntry[] = Array.from({ length: 36 }, (_, index) => ({
  id: id("audit", index),
  timestamp: isoAgo(3 + index * 17),
  actor: ["Admin Global", "Supervisor Bandung", "Biller Cimahi"][index % 3]!,
  role: (["ADMIN", "SUPERVISOR", "BILLER"] as const)[index % 3]!,
  action:
    ["LOGIN", "FILTER_CUSTOMERS", "EXPORT_REPORT", "RETRY_JOB", "VIEW_DATABASE", "UPDATE_SETTINGS"][index % 6]!,
  target: ["/dashboard-admin", "/customers", "/reports", "JOB-240612", "/database", "/settings"][index % 6]!,
  ip: `10.20.${index % 8}.${10 + index}`,
  status: index % 11 === 0 ? "DENIED" : index % 5 === 0 ? "SIMULATED" : "SUCCESS",
}));

export const notifications: NotificationItem[] = [
  { id: "n1", title: "Sinkronisasi selesai", detail: "1.284 inquiry berhasil diproses pada 14:20.", severity: "SUCCESS", time: isoAgo(10), read: false },
  { id: "n2", title: "CPU VPS tinggi", detail: "Penggunaan CPU mencapai 86% selama 5 menit.", severity: "WARNING", time: isoAgo(24), read: false },
  { id: "n3", title: "Retry queue meningkat", detail: "174 job menunggu retry; 12 masuk dead-letter.", severity: "CRITICAL", time: isoAgo(42), read: false },
  { id: "n4", title: "Backup database selesai", detail: "Snapshot 4,8 GB tersimpan di object storage.", severity: "SUCCESS", time: isoAgo(120), read: true },
  { id: "n5", title: "Mock GPS terdeteksi", detail: "2 perangkat biller melaporkan mock location.", severity: "WARNING", time: isoAgo(180), read: true },
  { id: "n6", title: "API Pitucode normal", detail: "Response time rata-rata 412 ms.", severity: "INFO", time: isoAgo(240), read: true },
];

export const users: UserRow[] = Array.from({ length: 18 }, (_, index) => ({
  id: id("user", index),
  name: index === 0 ? "Admin Global" : personName(index + 9),
  email: index === 0 ? "admin@bmax.id" : `user${index}@bmax.id`,
  role: (["ADMIN", "SUPERVISOR", "BILLER"] as const)[index % 3]!,
  ulp: index % 3 === 0 ? "Semua ULP" : ULPS[index % ULPS.length]!,
  status: index % 8 === 0 ? "SUSPENDED" : "AKTIF",
  lastLogin: isoAgo(5 + index * 40),
}));

export const regions: RegionMetric[] = ULPS.map((region, index) => {
  const billingsCount = 18000 + index * 1750;
  const paid = Math.floor(billingsCount * (0.78 + index * 0.012));
  return {
    region,
    customers: 18000 + index * 1450,
    billings: billingsCount,
    paid,
    unpaid: billingsCount - paid,
    collectionRate: Number(((paid / billingsCount) * 100).toFixed(1)),
  };
});

export const gpsBillers: GpsBiller[] = Array.from({ length: 12 }, (_, index) => {
  const biller = billers[index]!;
  const coords = coordinate(index + 20);
  return {
    id: biller.id,
    name: biller.name,
    username: biller.username,
    ulp: biller.ulp,
    ...coords,
    status: (["ONLINE", "IDLE", "OFFLINE"] as const)[index % 3]!,
    battery: 42 + ((index * 13) % 58),
    provider: ["Telkomsel", "Indosat", "XL", "Tri"][index % 4]!,
    mock: index % 7 === 0,
    backgroundPermission: index % 6 === 0 ? "Terbatas" : "Selalu",
    lastSeen: isoAgo(1 + index * 12),
    accuracy: 5 + (index % 6) * 4,
    address: `${STREETS[index % STREETS.length]} No. ${8 + index * 4}, Bandung`,
  };
});

export const gpsRoute: GpsPoint[] = Array.from({ length: 18 }, (_, index) => ({
  lat: -6.9175 + Math.sin(index / 2.8) * 0.015 + index * 0.0008,
  lng: 107.6191 + Math.cos(index / 3.1) * 0.02 + index * 0.0012,
  time: isoAgo(180 - index * 10),
}));

export const monthlyTrend = [
  { month: "Jan", billings: 168000, paid: 142000, unpaid: 26000 },
  { month: "Feb", billings: 171000, paid: 146000, unpaid: 25000 },
  { month: "Mar", billings: 174000, paid: 150000, unpaid: 24000 },
  { month: "Apr", billings: 178000, paid: 154000, unpaid: 24000 },
  { month: "Mei", billings: 181000, paid: 158000, unpaid: 23000 },
  { month: "Jun", billings: 184000, paid: 162000, unpaid: 22000 },
  { month: "Jul", billings: 186000, paid: 164000, unpaid: 22000 },
  { month: "Agu", billings: 187000, paid: 166000, unpaid: 21000 },
  { month: "Sep", billings: 188000, paid: 167000, unpaid: 21000 },
  { month: "Okt", billings: 188500, paid: 168000, unpaid: 20500 },
  { month: "Nov", billings: 189000, paid: 168800, unpaid: 20200 },
  { month: "Des", billings: 189124, paid: 168800, unpaid: 20324 },
];

export const inquiryHourly = Array.from({ length: 14 }, (_, index) => ({
  hour: `${String(7 + index).padStart(2, "0")}:00`,
  success: 420 + ((index * 137) % 380),
  failed: 8 + ((index * 17) % 34),
  retry: 3 + ((index * 11) % 18),
}));

export const activity: ActivityItem[] = [
  { id: "a1", title: "Sinkronisasi Pitucode selesai", detail: "1.284 inquiry • 99,2% sukses", time: "2 menit lalu", tone: "emerald" },
  { id: "a2", title: "Retry queue menurun", detail: "174 → 42 job menunggu", time: "8 menit lalu", tone: "blue" },
  { id: "a3", title: "Mock GPS terdeteksi", detail: "2 biller perlu verifikasi lapangan", time: "21 menit lalu", tone: "amber" },
  { id: "a4", title: "Backup database selesai", detail: "Snapshot 4,8 GB tersimpan", time: "1 jam lalu", tone: "emerald" },
  { id: "a5", title: "Container cloudflared restart", detail: "Restart ke-7 dalam 12 menit", time: "1 jam lalu", tone: "red" },
  { id: "a6", title: "Laporan ULP Bandung diekspor", detail: "Admin Global • CSV", time: "2 jam lalu", tone: "blue" },
];

export const summary = {
  customers: 145756,
  billings: 189124,
  billers: 106,
  invoices: 87043,
  payments: 77250,
  unpaid: 9793,
  syncRate: 99.2,
  dbSizeGb: 4.8,
  vps: { core: 8, ramGb: 16, diskGb: 120, cpu: 42, ram: 63, disk: 71, load: 1.84, uptime: "18d 4h 12m" },
};
