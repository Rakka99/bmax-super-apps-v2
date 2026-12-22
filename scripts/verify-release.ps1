$ErrorActionPreference = "Stop"
$required = @("KEYSTORE_PATH", "STORE_PASSWORD", "KEY_PASSWORD", "SUPABASE_URL", "SUPABASE_ANON_KEY")
foreach ($name in $required) {
  if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($name))) {
    throw "ERROR: $name is required for release validation."
  }
}
Write-Host "Release environment validation passed."
