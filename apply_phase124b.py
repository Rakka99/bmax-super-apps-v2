import pathlib
import sys
import time

# Add the remote_sql module path
sys.path.insert(0, r'.work\phase_124_20261219')
from remote_sql import run

# Read migration file
mig_path = pathlib.Path(r'supabase\\migrations\\phase_124b_ulp_isolation_rls.sql')
mig_content = mig_path.read_text(encoding='utf-8')

# Construct SQL with proper timeout settings
sql = f"begin;\nset local lock_timeout = '3s';\nset local statement_timeout = '60s';\n{mig_content}\ncommit;"

# Execute
t0 = time.time()
p = run(sql, aligned=False)
elapsed = time.time() - t0

print(f'rc: {p.returncode}')
print(f'elapsed: {round(elapsed, 2)} seconds')
if p.stderr:
    print('STDERR:', p.stderr.decode()[:3000])
if p.stdout:
    print('STDOUT:', p.stdout.decode()[:2000])