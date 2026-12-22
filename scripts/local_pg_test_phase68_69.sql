-- Uji panggilan RPC pencarian global sebagai SESI BILLER (klaim JWT tiruan, seperti aplikasi).
-- Ekspektasi setelah phase_69: baris = 4, biller_berbeda = 2 (RAHMAT KARDIAT + SUHERMAN).
select set_config('request.jwt.claims',
                  json_build_object('sub', '11111111-1111-1111-1111-111111111111')::text, false);

select count(*) as baris,
       count(distinct biller_name) as biller_berbeda,
       count(latitude) as ada_latitude,
       min(rbm_code) as contoh_rbm,
       min(gardu) as contoh_gardu
  from public.search_global_customers('R1', 50, 0);

-- Kata kunci gardu + RBM (AND antar token) dan pencarian nama biller lain.
select count(*) as baris_gardu_rbm from public.search_global_customers('JLSC SAAKKGB', 50, 0);
select count(*) as baris_biller_lain from public.search_global_customers('SUHERMAN', 50, 0);
