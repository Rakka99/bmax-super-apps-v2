#!/bin/bash
# Monitor backfill adipsh Oktober — sampel tiap 5 menit sampai 10:36 UTC.
LOG=/root/adipsh_monitor_20261025.log
DB="docker exec supabase-db psql -U postgres -d postgres -At -F |"

while true; do
  hhmm=$(date -u +%H%M)
  if [ "$hhmm" -ge 1036 ]; then
    echo "$(date -u +%FT%TZ)|STOP_HARD_LIMIT" >> "$LOG"
    break
  fi

  read -r cov total <<< "$(docker exec supabase-db psql -U postgres -d postgres -At -F ' ' -c "select count(*) filter (where b.id is not null), count(*) from customers c left join billings b on b.customer_id=c.id and b.period='202610' where c.biller_id='53511.adipsh' and c.status='ACTIVE';")"
  cur=$(docker exec supabase-db psql -U postgres -d postgres -At -c "select coalesce(config_value->>'last_idpel','-') from system_configuration where config_key='pitu_missing_cursor_53511_adipsh';")
  job=$(docker exec supabase-db psql -U postgres -d postgres -At -F ' ' -c "select coalesce(status,'-'), coalesce(total_records,0), coalesce(updated_records,0), coalesce(failed_records,0), coalesce(to_char(completed_at,'HH24:MI:SS'),'-') from sync_jobs where job_type='PITU_PLN_STATUS' and metadata->>'biller_username'='53511.adipsh' order by started_at desc limit 1;")
  echo "$(date -u +%FT%TZ)|$cov|$total|$cur|$job" >> "$LOG"
  sleep 300
done
