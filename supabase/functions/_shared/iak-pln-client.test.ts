/**
 * Tes modul klien IAK. Dapat dijalankan tanpa Deno:
 *   bun test supabase/functions/_shared/iak-pln-client.test.ts
 */

import { describe, expect, test } from 'bun:test'

import {
  CircuitBreaker,
  collectIakPeriods,
  inquireWithFallback,
  formatIakPeriodLabel,
  iakInquirySign,
  isProviderSuccess,
  md5Hex,
  normalizeIakResponse,
  readIakConfig,
  resolveProviderPlan,
} from './iak-pln-client.ts'

describe('md5Hex', () => {
  test('vektor uji RFC 1321', () => {
    expect(md5Hex('')).toBe('d41d8cd98f00b204e9800998ecf8427e')
    expect(md5Hex('abc')).toBe('900150983cd24fb0d6963f7d28e17f72')
    expect(md5Hex('The quick brown fox jumps over the lazy dog')).toBe('9e107d9d372bb6826bd81d3542a419d6')
    expect(md5Hex('message digest')).toBe('f96b697d7cb7938d525a2f31aaf161d0')
    expect(md5Hex('a'.repeat(200))).toMatch(/^[0-9a-f]{32}$/)
  })

  test('sign inquiry = md5(username + api_key + ref_id)', () => {
    expect(iakInquirySign('081776900616', 'secret', 'REF1')).toBe(md5Hex('081776900616secretREF1'))
  })
})

const IAK_SANDBOX_SUCCESS = {
  data: {
    tr_id: 353062114,
    code: 'PLNPOSTPAID',
    hp: '530000000000',
    tr_name: 'SUBSCRIBER NAME',
    period: '201608',
    nominal: 2400000,
    admin: 2750,
    ref_id: 'invt1',
    response_code: '00',
    message: 'INQUIRY SUCCESS',
    price: 2402750,
    selling_price: 2400950,
    desc: {
      tarif: 'R1',
      daya: 1300,
      lembar_tagihan: '1',
      tagihan: { detail: [{ periode: '201608', nilai_tagihan: '2400000', admin: '2750', denda: '0', total: 2402750 }] },
    },
  },
  meta: [],
}

describe('normalizeIakResponse', () => {
  test('SUCCESS/00 dipetakan ke kontrak PituCode', () => {
    const normalized = normalizeIakResponse(IAK_SANDBOX_SUCCESS, { idpel: '530000000000', refId: 'invt1' })
    expect(normalized.status).toBe('SUCCESS')
    expect(normalized.rescode).toBe('00')
    expect(normalized.data?.nomor_id_pelanggan).toBe('530000000000')
    expect(normalized.data?.periode_tagihan).toBe('AGU 2016 (1 Bulan)')
    expect(normalized.data?.jumlah_tagihan_excl_fee).toBe(2400000)
    expect(normalized.data?.jumlah_admin).toBe(2750)
    expect(normalized.data?.jumlah_tagihan_total).toBe(2402750)
    expect(normalized.data?.tarif).toBe('R1')
    expect(normalized.data?.daya).toBe(1300)
    expect(isProviderSuccess(normalized)).toBe(true)
  })

  test('kode error tidak pernah dianggap sukses', () => {
    const normalized = normalizeIakResponse(
      { data: { response_code: '14', message: 'NO PELANGGAN TIDAK DITEMUKAN' }, meta: [] },
      { idpel: '530000000000', refId: 'x' },
    )
    expect(normalized.status).toBe('ERROR')
    expect(normalized.rescode).toBe('14')
    expect(isProviderSuccess(normalized)).toBe(false)
  })

  test('102 IP diblok juga ERROR', () => {
    const normalized = normalizeIakResponse(
      { data: { response_code: '102', message: 'INVALID IP ADDRESS 1.2.3.4' }, meta: [] },
      { idpel: '1', refId: 'x' },
    )
    expect(normalized.status).toBe('ERROR')
    expect(isProviderSuccess(normalized)).toBe(false)
  })

  test('payload tanpa data menghasilkan data null (EMPTY_RESPONSE di validator)', () => {
    const normalized = normalizeIakResponse({ error: true }, { idpel: '1', refId: 'x' })
    expect(normalized.data).toBeNull()
    expect(isProviderSuccess(normalized)).toBe(false)
  })

  test('lembar tagihan multi-bulan menjadi label rentang', () => {
    const multi = {
      data: {
        response_code: '00',
        hp: '530000000000',
        nominal: 500000,
        admin: 2750,
        period: '201609',
        desc: {
          tagihan: {
            detail: [
              { periode: '201609', nilai_tagihan: '250000', denda: '1000' },
              { periode: '201610', nilai_tagihan: '250000', denda: '0' },
            ],
          },
        },
      },
    }
    const normalized = normalizeIakResponse(multi, { idpel: '530000000000', refId: 'x' })
    expect(normalized.data?.periode_tagihan).toBe('SEP 2016 - OKT 2016 (2 Bulan)')
    expect(normalized.data?.jumlah_denda).toBe(1000)
  })
})

describe('periode IAK', () => {
  test('periode hanya dari period bila detail kosong', () => {
    expect(collectIakPeriods({ period: '202608' })).toEqual(['202608'])
  })
  test('label tunggal & tanpa periode', () => {
    expect(formatIakPeriodLabel(['202610'])).toBe('OKT 2026 (1 Bulan)')
    expect(formatIakPeriodLabel([])).toBeNull()
  })
  test('bulan tidak sah dibuang', () => {
    expect(collectIakPeriods({ period: '202613' })).toEqual([])
  })
})

describe('konfigurasi & routing', () => {
  test('kredensial kosong dilaporkan sebagai missing, bukan dipakai', () => {
    const { config, missing } = readIakConfig(() => undefined)
    expect(config).toBeNull()
    expect(missing).toEqual(['IAK_USERNAME', 'IAK_API_KEY'])
  })

  test('default produksi, sandbox bila diminta', () => {
    const env = (map: Record<string, string>) => (key: string) => map[key]
    const prod = readIakConfig(env({ IAK_USERNAME: 'u', IAK_API_KEY: 'k' })).config
    expect(prod?.url).toContain('postpaid.iak.id')
    expect(prod?.productCode).toBe('PLNPOSTPAID')
    expect(prod?.timeoutMs).toBe(45000)
    const sandbox = readIakConfig(env({ IAK_USERNAME: 'u', IAK_API_KEY: 'k', IAK_MODE: 'sandbox' })).config
    expect(sandbox?.url).toContain('testpostpaid.mobilepulsa.net')
  })

  test('plan default PITUCODE -> IAK, fallback bisa dimatikan', () => {
    const empty = () => undefined
    expect(resolveProviderPlan(empty)).toEqual({ primary: 'PITUCODE', fallback: 'IAK' })
    expect(resolveProviderPlan((k) => (k === 'PLN_PROVIDER_FALLBACK' ? 'NONE' : undefined))).toEqual({
      primary: 'PITUCODE',
      fallback: null,
    })
    expect(resolveProviderPlan((k) => (k === 'PLN_PROVIDER_PRIMARY' ? 'IAK' : undefined))).toEqual({
      primary: 'IAK',
      fallback: 'PITUCODE',
    })
  })
})

describe('routing fallback', () => {
  test('IAK sandbox tidak pernah dipakai untuk fallback otomatis', async () => {
    const env = (key: string) =>
      ({ IAK_USERNAME: 'u', IAK_API_KEY: 'k', IAK_MODE: 'sandbox' })[key]
    const result = await inquireWithFallback({
      idpel: '530000000000',
      period: '202610',
      env,
      pitu: null,
      iak: readIakConfig(env).config,
    })
    expect(result.usedProvider).toBeNull()
    expect(result.attempts.map((a) => a.skipped)).toEqual(['MISSING_CREDENTIALS', 'SANDBOX_MODE'])
  })

  test('saat semua provider gagal, respons terakhir tetap dibawa + usedFallback jujur', async () => {
    const original = globalThis.fetch
    // Kedua provider membalas "bukan transaksi sukses" (PituCode 200 tanpa data, IAK 01 lunas).
    globalThis.fetch = (async () =>
      new Response(JSON.stringify({ data: { response_code: '01', message: 'TAGIHAN SUDAH LUNAS' } }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })) as unknown as typeof fetch
    try {
      const env = (key: string) =>
        ({ IAK_USERNAME: 'u', IAK_API_KEY: 'k', IAK_MODE: 'production' })[key]
      const result = await inquireWithFallback({
        idpel: '535110396781',
        period: '202609',
        env,
        pitu: { url: 'http://pitu.test/inquiry', apiKey: 'x', timeoutMs: 500 },
        iak: readIakConfig(env).config,
      })
      expect(result.usedProvider).toBe('IAK')
      expect(result.usedFallback).toBe(true)
      expect(result.response?.rescode).toBe('01')
      expect(result.attempts.length).toBe(2)
    } finally {
      globalThis.fetch = original
    }
  })
})

describe('CircuitBreaker', () => {
  test('buka setelah ambang kegagalan, lalu half-open saat cooldown lewat', () => {
    let now = 0
    const breaker = new CircuitBreaker(2, 1000, () => now)
    expect(breaker.allow()).toBe(true)
    breaker.recordFailure()
    expect(breaker.allow()).toBe(true)
    breaker.recordFailure()
    expect(breaker.allow()).toBe(false)
    expect(breaker.snapshot().state).toBe('OPEN')
    now = 1500
    expect(breaker.allow()).toBe(true)
    expect(breaker.snapshot().state).toBe('HALF_OPEN')
    breaker.recordSuccess()
    expect(breaker.snapshot().state).toBe('CLOSED')
    expect(breaker.snapshot().failures).toBe(0)
  })
})
