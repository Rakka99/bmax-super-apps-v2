import { createClient } from "npm:@supabase/supabase-js@2";
const PITU_URL = "https://api.pitucode.com/cek-tagihan-pln";
const TARGET_PERIOD = "202610";
const MAX_BATCH = 5;
const GAP_MS = 8500;
const TIMEOUT_MS = 15000;
const MAX_ATTEMPTS = 3;
const json = (v: unknown, s = 200) => new Response(JSON.stringify(v), { status:s, headers:{"Content-Type":"application/json"} });
const sleep = (ms:number) => new Promise(r=>setTimeout(r,ms));
function authorized(req:Request,key:string) { const v=req.headers.get("apikey")||req.headers.get("x-engine-key")||""; return Boolean(key&&v&&v===key); }
function maintenance() {
 const p=new Intl.DateTimeFormat("en-US",{timeZone:"Asia/Jakarta",hour:"2-digit",minute:"2-digit",hour12:false}).formatToParts(new Date());
 const h=Number(p.find(x=>x.type==="hour")?.value??0), m=Number(p.find(x=>x.type==="minute")?.value??0), t=h*60+m;
 return t>=1425||t<30;
}
function field(o:any,ks:string[]) { if(!o||typeof o!=="object")return null; for(const k of ks){const v=o[k];if(v!==undefined&&v!==null&&String(v).trim()!=="")return v;}return null; }
function normalizePeriod(v:any):string|null {
 if(v===undefined||v===null||String(v).trim()==="")return null;
 const raw=String(v).trim().toUpperCase().replace(/\(\s*\d+\s*BULAN\s*\)/gi,"").trim();
 const digits=raw.replace(/[^0-9]/g,""); if(/^\d{6}$/.test(digits))return digits;
 const m=raw.match(/\b(JANUARI|JAN|FEBRUARI|FEB|MARET|MAR|APRIL|APR|MEI|MAY|JUNI|JUN|JULI|JUL|AGUSTUS|AGU|SEPTEMBER|SEPT|SEP|OKTOBER|OKT|OCT|NOVEMBER|NOV|DESEMBER|DES|DECEMBER|DEC)\s+(\d{4})\b/);
 if(!m)return null;
 const months:Record<string,string>={JANUARI:"01",JAN:"01",FEBRUARI:"02",FEB:"02",MARET:"03",MAR:"03",APRIL:"04",APR:"04",MEI:"05",MAY:"05",JUNI:"06",JUN:"06",JULI:"07",JUL:"07",AGUSTUS:"08",AGU:"08",SEPTEMBER:"09",SEPT:"09",SEP:"09",OKTOBER:"10",OKT:"10",OCT:"10",NOVEMBER:"11",NOV:"11",DESEMBER:"12",DES:"12",DECEMBER:"12",DEC:"12"};
 return months[m[1]]?m[2]+months[m[1]]:null;
}
Deno.serve(async(req:Request)=>{
 if(req.method!=="POST")return json({error:"method_not_allowed"},405);
 const pituKey=Deno.env.get("PITU_API_KEY")||"";
 if(!pituKey)return json({error:"PITU_API_KEY_NOT_CONFIGURED"},503);
 if(!authorized(req,pituKey))return json({error:"unauthorized"},401);
 if(maintenance())return json({success:true,skipped:true,reason:"provider_maintenance_window"});
 const su=Deno.env.get("SUPABASE_URL"), sr=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
 if(!su||!sr)return json({error:"SUPABASE_ENV_NOT_CONFIGURED"},503);
 const db=createClient(su,sr,{auth:{autoRefreshToken:false,persistSession:false}});
 let body:any={};try{body=await req.json();}catch{}
 const period=String(body.period??TARGET_PERIOD);
 if(period!==TARGET_PERIOD)return json({error:"period_not_allowed",allowed_period:TARGET_PERIOD},400);
 const limit=Math.min(MAX_BATCH,Math.max(1,Math.floor(Number(body.max_records)||MAX_BATCH)));
 const startedAt=new Date().toISOString();
 const running=await db.from("sync_jobs").select("id").eq("job_type","PITU_CATEGORY_AUDIT").eq("period",period).eq("status","RUNNING").limit(1);
 if(running.error)return json({error:"audit_running_check_failed",detail:running.error.message},500);
 if(running.data?.length)return json({success:true,skipped:true,reason:"category_audit_already_running"});
 const created=await db.from("sync_jobs").insert({
   job_type:"PITU_CATEGORY_AUDIT",source:"PituCode",status:"RUNNING",started_at:startedAt,period,scope:"CATEGORY_AUDIT_ONLY",
   metadata:{audit_only:true,max_records:limit,request_gap_ms:GAP_MS,request_timeout_ms:TIMEOUT_MS,concurrency:1,
    billing_writes:false,fields_protected:["billings.category","billings.status","billings.amount"]}
 }).select("id").single();
 if(created.error||!created.data?.id)return json({error:"audit_job_create_failed",detail:created.error?.message??"missing job id"},500);
 const jobId=created.data.id;
 let processed=0,withPeriod=0,unverified=0,retried=0,errors=0,rateLimited=false,lastStarted=0;
 try {
  const staleLimit=new Date(Date.now()-15*60_000).toISOString();
  const stale=await db.from("pitu_category_audit_queue").update({status:"PENDING",updated_at:new Date().toISOString(),last_error:"STALE_PROCESSING_RECOVERED"})
   .eq("status","PROCESSING").lt("updated_at",staleLimit).lt("attempt_count",MAX_ATTEMPTS);
  if(stale.error)throw new Error("stale_queue_recovery_failed:"+stale.error.message);
  const exhausted=await db.from("pitu_category_audit_queue").update({status:"FAILED",updated_at:new Date().toISOString(),last_error:"STALE_PROCESSING_MAX_ATTEMPTS"})
   .eq("status","PROCESSING").lt("updated_at",staleLimit).gte("attempt_count",MAX_ATTEMPTS);
  if(exhausted.error)throw new Error("stale_queue_failure_failed:"+exhausted.error.message);
  const qs=await db.from("pitu_category_audit_queue")
   .select("id,billing_id,customer_id,period,idpel,biller_id,billing_category_before,billing_status_before,billing_amount_before,attempt_count")
   .eq("period",period).eq("status","PENDING").lte("next_attempt_at",new Date().toISOString())
   .order("created_at",{ascending:true}).limit(limit);
  if(qs.error)throw new Error("queue_lookup_failed:"+qs.error.message);
  for(const c of (qs.data||[])){
   const attempt=Number(c.attempt_count||0)+1;
   const claim=await db.from("pitu_category_audit_queue").update({status:"PROCESSING",attempt_count:attempt,last_attempt_at:new Date().toISOString(),updated_at:new Date().toISOString(),last_error:null})
    .eq("id",c.id).eq("status","PENDING").select("id,attempt_count").maybeSingle();
   if(claim.error)throw new Error("queue_claim_failed:"+claim.error.message);
   if(!claim.data)continue;
   if(lastStarted){const wait=GAP_MS-(Date.now()-lastStarted);if(wait>0)await sleep(wait);}
   lastStarted=Date.now();
   let respData:any=null,http=0,elapsed=0,netError:string|null=null;
   const ctl=new AbortController(), timer=setTimeout(()=>ctl.abort("request_timeout"),TIMEOUT_MS);
   try{
    const url=new URL(PITU_URL);url.searchParams.set("customer_number",String(c.idpel));
    const t0=Date.now();
    const r=await fetch(url,{method:"GET",headers:{"x-api-key":pituKey,"Accept":"application/json","Cache-Control":"no-cache"},signal:ctl.signal});
    http=r.status;const raw=await r.text();elapsed=Date.now()-t0;
    try{respData=JSON.parse(raw);}catch{respData={_raw:raw.slice(0,12000)};}
   }catch(e){
    netError=String(e??"provider_request_error").slice(0,1200);
    http=String(e??"").toLowerCase().includes("abort")?408:0;elapsed=Date.now()-lastStarted;respData={request_error:netError,timeout:http===408};
   }finally{clearTimeout(timer);}
   const d=respData&&typeof respData==="object"?respData:{}, detail=d.detail&&typeof d.detail==="object"?d.detail:{};
   const payload=d.data&&typeof d.data==="object"?d.data:(detail.data&&typeof detail.data==="object"?detail.data:(Object.keys(detail).length?detail:d));
   const pStatus=String(d.status??"").trim().toUpperCase()||null;
   const rescode=String(d.rescode??detail.rescode??detail.code??"").trim()||null;
   const rv=field(payload,["periode_tagihan","period","periode","bulan_tagihan","bill_period","bl_th"])
      ??field(detail,["periode_tagihan","period","periode","bulan_tagihan","bill_period","bl_th"])
      ??field(d,["periode_tagihan","period","periode","bulan_tagihan","bill_period","bl_th"]);
   const rawPeriod=rv===null?null:(String(rv).trim()||null);
   const mm=rawPeriod?.match(/\(\s*(\d+)\s*BULAN\s*\)/i), monthCount=mm?Number(mm[1]):null;
   const normalized=normalizePeriod(rawPeriod);
   let recommended:string|null=null,evidence="UNVERIFIED_PROVIDER_RESPONSE";
   const success=http===200&&pStatus==="SUCCESS";
   if(success&&rawPeriod&&monthCount!==null&&(monthCount===2||monthCount===3)){
    recommended="IRISAN";evidence="VALID_CONSOLIDATED_PERIOD";withPeriod++;
   }else if(success&&rawPeriod&&monthCount===1&&normalized&&normalized<=period){
    recommended="KOREKTIF";evidence="VALID_SINGLE_MONTH_PERIOD";withPeriod++;
   }else if(success&&rawPeriod&&monthCount!==null){
    evidence="PERIOD_NEEDS_MANUAL_REVIEW";
   }else if(success&&!rawPeriod){
    evidence="PROVIDER_SUCCESS_PERIOD_MISSING";
   }else{
    evidence=http===429?"PROVIDER_HTTP_429":((http===408||http===0)?"REQUEST_TIMEOUT_OR_NETWORK_ERROR":(http>=500?"PROVIDER_HTTP_5XX":"PROVIDER_RESPONSE_NOT_VALID"));
   }
   const reason=(netError??String(d.message??detail.message??detail.detail??(http===429?"provider_rate_limited":"")).slice(0,1200))||null;
   const ins=await db.from("pitu_category_audit_results").insert({
    queue_id:c.id,billing_id:c.billing_id,customer_id:c.customer_id,period,idpel:c.idpel,biller_id:c.biller_id,
    attempt_number:attempt,provider_http_status:http,provider_status:pStatus,provider_rescode:rescode,provider_reason:reason,
    provider_period_raw:rawPeriod,provider_month_count:monthCount,normalized_provider_period:normalized,
    recommended_category:recommended,evidence_status:evidence,billing_category_before:c.billing_category_before,
    billing_status_before:c.billing_status_before,billing_amount_before:c.billing_amount_before,
    response_json:respData,elapsed_ms:elapsed,queried_at:new Date().toISOString()
   });
   if(ins.error)throw new Error("audit_result_insert_failed:"+ins.error.message);
   const retryable=http===429||http===408||http===0||http>=500;
   const nextStatus=recommended?"COMPLETED":(retryable&&attempt<MAX_ATTEMPTS?"PENDING":"UNVERIFIED");
   const nextAt=new Date(Date.now()+(http===429?30:10)*60_000).toISOString();
   const upd=await db.from("pitu_category_audit_queue").update({
    status:nextStatus,next_attempt_at:retryable&&attempt<MAX_ATTEMPTS?nextAt:new Date().toISOString(),
    last_error:nextStatus==="PENDING"?(reason??evidence):(nextStatus==="UNVERIFIED"?evidence:null),updated_at:new Date().toISOString()
   }).eq("id",c.id);
   if(upd.error)throw new Error("queue_result_update_failed:"+upd.error.message);
   processed++;
   if(nextStatus==="UNVERIFIED")unverified++;
   if(nextStatus==="PENDING")retried++;
   if(http===429){rateLimited=true;break;}
   if(http===408||http===0||http>=500)break;
  }
  const pending=await db.from("pitu_category_audit_queue").select("id",{count:"exact",head:true}).eq("period",period).eq("status","PENDING");
  const summary={audit_only:true,processed,with_period_evidence:withPeriod,unverified,retried,rate_limited:rateLimited,batch_limit:limit,concurrency:1,request_gap_ms:GAP_MS,pending_remaining:pending.count??null,billing_category_updates:0,billing_status_updates:0,billing_amount_updates:0};
  const done=await db.from("sync_jobs").update({status:"COMPLETED",completed_at:new Date().toISOString(),total_records:processed,updated_records:0,failed_records:errors,error_count:errors,metadata:summary}).eq("id",jobId);
  if(done.error)throw new Error("audit_job_finalize_failed:"+done.error.message);
  return json({success:true,job_id:jobId,period,...summary});
 }catch(e){
  errors++;const msg=String(e??"category audit error").slice(0,1800);
  await db.from("sync_jobs").update({status:"FAILED",completed_at:new Date().toISOString(),error_count:errors,failed_records:errors,metadata:{audit_only:true,billing_category_updates:0,billing_status_updates:0,billing_amount_updates:0,error:msg}}).eq("id",jobId);
  return json({success:false,job_id:jobId,error:msg,billing_category_updates:0,billing_status_updates:0,billing_amount_updates:0},500);
 }
});