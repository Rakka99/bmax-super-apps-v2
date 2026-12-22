export const ROLES = ["ADMIN", "SUPERVISOR", "BILLER"] as const;
export type Role = (typeof ROLES)[number];

export type Session = {
  name: string;
  email: string;
  role: Role;
  ulp: string;
  initials: string;
};

export type NavItem = {
  href: string;
  label: string;
  icon: string;
  roles: Role[];
  badge?: string;
};

export type NavGroup = {
  title: string;
  items: NavItem[];
};

export type Customer = {
  id: string;
  idpel: string;
  name: string;
  ulp: string;
  tariff: string;
  power: number;
  category: "PREVENTIF" | "KOREKTIF" | "IRISAN";
  status: "AKTIF" | "NONAKTIF";
  bill: number;
  address: string;
  phone: string;
  rbm: string;
  meterNo: string;
  gardu: string;
  tiang: string;
  lat: number;
  lng: number;
};

export type Billing = {
  id: string;
  idpel: string;
  customer: string;
  period: string;
  category: "PREVENTIF" | "KOREKTIF" | "IRISAN";
  status: "PAID" | "UNPAID";
  amount: number;
  admin: number;
  rptag: number;
  biller: string;
  rbm: string;
  dueDate: string;
};

export type Biller = {
  id: string;
  name: string;
  username: string;
  code: string;
  ulp: string;
  customers: number;
  paid: number;
  unpaid: number;
  collectionRate: number;
  status: "ONLINE" | "OFFLINE" | "PERLU TINDAKAN";
  lastActive: string;
};

export type Invoice = {
  id: string;
  invoiceNo: string;
  idpel: string;
  customer: string;
  period: string;
  amount: number;
  status: "PAID" | "UNPAID" | "VOID";
  method: string;
  issuedAt: string;
};

export type Payment = {
  id: string;
  reference: string;
  invoiceNo: string;
  customer: string;
  amount: number;
  method: string;
  status: "SETTLED" | "PENDING" | "FAILED";
  paidAt: string;
};

export type PrintHistory = {
  id: string;
  invoiceNo: string;
  customer: string;
  biller: string;
  printedAt: string;
  status: "BERHASIL" | "GAGAL" | "MONITORING";
  copies: number;
};

export type SyncJob = {
  id: string;
  jobId: string;
  username: string;
  type: "INQUIRY" | "BILLING" | "CUSTOMER";
  status: "SUCCESS" | "FAILED" | "PENDING" | "RETRY";
  attempts: number;
  latency: number;
  updatedAt: string;
  message: string;
};

export type QueueItem = {
  id: string;
  jobId: string;
  queue: "INQUIRY" | "RETRY" | "DEAD";
  username: string;
  priority: "HIGH" | "NORMAL" | "LOW";
  attempts: number;
  nextRun: string;
  status: "WAITING" | "RUNNING" | "FAILED";
};

export type DbTable = {
  name: string;
  rows: number;
  sizeMb: number;
  indexes: number;
  bloat: number;
  lastVacuum: string;
};

export type SlowQuery = {
  id: string;
  query: string;
  calls: number;
  meanMs: number;
  totalMs: number;
  table: string;
};

export type Container = {
  id: string;
  name: string;
  image: string;
  status: "RUNNING" | "RESTARTING" | "STOPPED";
  cpu: number;
  memoryMb: number;
  restarts: number;
  uptime: string;
};

export type Worker = {
  id: string;
  name: string;
  status: "RUNNING" | "DEGRADED" | "STOPPED";
  heartbeat: string;
  processed: number;
  failed: number;
  queue: number;
  latency: number;
};

export type LogEntry = {
  id: string;
  timestamp: string;
  level: "INFO" | "WARN" | "ERROR" | "DEBUG";
  service: string;
  message: string;
  trace: string;
};

export type Incident = {
  id: string;
  code: string;
  title: string;
  severity: "CRITICAL" | "WARNING" | "INFO";
  status: "OPEN" | "INVESTIGATING" | "RESOLVED";
  requester: string;
  createdAt: string;
  result: string;
};

export type AuditEntry = {
  id: string;
  timestamp: string;
  actor: string;
  role: Role;
  action: string;
  target: string;
  ip: string;
  status: "SUCCESS" | "DENIED" | "SIMULATED";
};

export type NotificationItem = {
  id: string;
  title: string;
  detail: string;
  severity: "SUCCESS" | "WARNING" | "CRITICAL" | "INFO";
  time: string;
  read: boolean;
};

export type UserRow = {
  id: string;
  name: string;
  email: string;
  role: Role;
  ulp: string;
  status: "AKTIF" | "SUSPENDED";
  lastLogin: string;
};

export type RegionMetric = {
  region: string;
  customers: number;
  billings: number;
  paid: number;
  unpaid: number;
  collectionRate: number;
};

export type GpsBiller = {
  id: string;
  name: string;
  username: string;
  ulp: string;
  lat: number;
  lng: number;
  status: "ONLINE" | "IDLE" | "OFFLINE";
  battery: number;
  provider: string;
  mock: boolean;
  backgroundPermission: string;
  lastSeen: string;
  accuracy: number;
  address: string;
};

export type GpsPoint = {
  lat: number;
  lng: number;
  time: string;
};

export type ActivityItem = {
  id: string;
  title: string;
  detail: string;
  time: string;
  tone: "blue" | "emerald" | "amber" | "red";
};
