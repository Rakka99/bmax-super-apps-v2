import pathlib
from remote_sql import run

# Check if migration was applied
sql = "SELECT 'p124_policies' AS check, count(*) FROM pg_policies WHERE policyname LIKE '%p124%';"
p = run(sql, aligned=False)
print('Migration verification result:')
print(p.stdout.decode())