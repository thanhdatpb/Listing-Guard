"""Allowlisted aggregate report for PostgreSQL and observed application state."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys

UNKNOWN = "UNKNOWN"
PREFIX = "LISTING_GUARD_"
SETTINGS = {
    "TRADEMARK_CATALOG_VERSION": "",
    "TRADEMARK_ACTIVATION_FOLLOW": "false",
    "TRADEMARK_RULESET": "classpath:rulesets/trademark-risk-2026-11b.yaml",
    "TRADEMARK_SCORER_ENABLED": "false",
    "CONSOLE_ENABLED": "false",
    "CONSOLE_MODE": "classic",
    "APP_NAV_ENABLED": "false",
    "APP_WEB_ENABLED": "true",
    "WORKSPACE_ENABLED": "false",
    "WORKSPACE_AUDIT_ENABLED": "false",
    "WORKSPACE_AUDIT_AUTO_START": "true",
    "WORKSPACE_AUDIT_CONCURRENCY": "2",
    "WORKSPACE_AUDIT_POLL_INTERVAL": "5s",
    "WORKSPACE_AUDIT_DRIFT_INTERVAL": "30s",
    "WORKSPACE_AUDIT_SCHEDULE_CRON": "",
    "WORKSPACE_PROJECTS_ENABLED": "false",
    "WORKSPACE_ALERTS_MODE": "legacy",
    "WORKSPACE_ALERTS_INCLUDE_PENDING": "false",
    "WORKSPACE_ALERTS_EMAIL_ENABLED": "false",
    "WORKSPACE_ASSETS_ENABLED": "false",
    "AI_SIDECAR_BASE_URL": "",
    "WORKSPACE_BLOCK_ON_ERROR": "true",
}
DEEP_FIELDS = (
    "total_records", "eligible_records", "status_counts", "missing_normalized_marks",
    "missing_class_information", "missing_status_information", "duplicate_record_identifiers",
)
METADATA_FIELDS = (
    "latest_imported_version", "latest_imported_at", "latest_activated_version",
    "latest_activated_at", "latest_activation_reason", "resolved_catalog_version", "metadata_exists",
    "has_entries", "imported_at", "declared_source_date", "source_age_days", "catalog_age_days",
    "source_file_count", "earliest_file_source_date", "latest_file_source_date", "format_version",
    "normalization_pack", "normalizer_version", "normalization_hash", "import_records_read",
    "import_records_filtered", "import_records_merged", "import_records_loaded", "sync",
    "pg_trgm_installed",
)
IDENTIFIERS = (
    "latest_imported_version", "latest_activated_version", "resolved_catalog_version",
    "format_version", "normalization_pack", "normalizer_version",
)
VERSION = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,99}", re.ASCII)
ROOT = Path(__file__).resolve().parents[2]


def enum_setting(value, allowed):
    return value if value in allowed else UNKNOWN


def version_for_report(value):
    return value if value and VERSION.fullmatch(value) else UNKNOWN


def emit(args, report, status, reason, code):
    report.update(status=status, reason=reason)
    if args.json:
        print(json.dumps(report, sort_keys=True))
    else:
        print(f"{status} — {reason}")
        for key, value in report.items():
            if key not in ("status", "reason"):
                print(f"{key}: {json.dumps(value, ensure_ascii=False, sort_keys=True)}")
    return code


def run(args):
    report = dict.fromkeys((*METADATA_FIELDS, *DEEP_FIELDS), UNKNOWN)
    report.update(
        schema_version=1, db_status=UNKNOWN, metadata_status=UNKNOWN, catalog_availability=UNKNOWN,
        db_application_version_match=UNKNOWN, import_completion=UNKNOWN,
        partial_import_indicators=UNKNOWN, catalog_origin=UNKNOWN,
        real_catalog_readiness=UNKNOWN, official_source_coverage=UNKNOWN,
        application_ruleset_version=version_for_report(args.app_ruleset_version),
        application_catalog_version=version_for_report(args.app_version),
        application_catalog_state=args.app_state or UNKNOWN,
        inspection="deep" if args.deep else "bounded",
    )
    compose = ["docker", "compose", "--env-file", args.env_file, "-f",
               str(ROOT / "docker-compose.prod.yml"), "--profile", "prod"]
    if args.compose:
        # Read only known variables from the running API. Never request the whole environment.
        names = [PREFIX + key for key in SETTINGS]
        command = ('for key do if [ "$key" = LISTING_GUARD_AI_SIDECAR_BASE_URL ]; then '
                   'if [ -n "${LISTING_GUARD_AI_SIDECAR_BASE_URL:-}" ]; then printf "configured\\n"; else printf "\\n"; fi; '
                   'else printenv "$key" || printf "\\n"; fi; done')
        try:
            result = subprocess.run(compose + ["exec", "-T", "api", "sh", "-c", command, "sh", *names],
                                    capture_output=True, encoding="utf-8", errors="replace", timeout=15, check=True)
            settings = result.stdout.split("\n")[:-1]
            if len(settings) != len(names):
                raise ValueError
            config = {key: value or SETTINGS[key] for key, value in zip(SETTINGS, settings)}
        except (OSError, subprocess.SubprocessError, ValueError):
            return emit(args, report, UNKNOWN, "APPLICATION_CONFIGURATION_UNAVAILABLE", 4)
        client = compose + ["exec", "-T", "postgres", "sh", "-c",
                            'LC_ALL=C PGCONNECT_TIMEOUT=5 exec psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"', "sh"]
        report["configuration_source"] = "compose_running_api_environment"
    else:
        config = {key: os.environ.get(PREFIX + key, default) for key, default in SETTINGS.items()}
        report["configuration_source"] = "operator_environment"
        if not (os.environ.get("PGSERVICE") or all(os.environ.get(key) for key in ("PGHOST", "PGDATABASE", "PGUSER"))):
            return emit(args, report, UNKNOWN, "DATABASE_TARGET_REQUIRED", 4)
        client = ["psql"]

    version = config["TRADEMARK_CATALOG_VERSION"].strip()
    follow = enum_setting(config["TRADEMARK_ACTIVATION_FOLLOW"].lower(), ("true", "false"))
    ruleset = config["TRADEMARK_RULESET"]
    alerts = enum_setting(config["WORKSPACE_ALERTS_MODE"].lower(), ("project", "legacy"))
    report.update(
        configured_catalog_version=version_for_report(version) if version else "NOT_CONFIGURED",
        activation_follow=follow,
        configured_ruleset=ruleset if re.fullmatch(r"classpath:rulesets/[\w.-]+\.ya?ml", ruleset, re.ASCII) else UNKNOWN,
        project_alerts_mode=alerts,
        console_mode=enum_setting(config["CONSOLE_MODE"].strip().lower(), ("workspace", "classic")),
        workspace_audit_concurrency=enum_setting(config["WORKSPACE_AUDIT_CONCURRENCY"], tuple("12345678")),
    )
    for key in (
        "CONSOLE_ENABLED", "APP_NAV_ENABLED", "APP_WEB_ENABLED", "WORKSPACE_ENABLED",
        "WORKSPACE_AUDIT_ENABLED", "WORKSPACE_AUDIT_AUTO_START",
        "WORKSPACE_PROJECTS_ENABLED", "WORKSPACE_ALERTS_INCLUDE_PENDING", "WORKSPACE_ALERTS_EMAIL_ENABLED",
        "WORKSPACE_BLOCK_ON_ERROR",
        "WORKSPACE_ASSETS_ENABLED",
        "TRADEMARK_SCORER_ENABLED",
    ):
        report[key.lower()] = enum_setting(config[key].lower(), ("true", "false"))
    for key in ("WORKSPACE_AUDIT_POLL_INTERVAL", "WORKSPACE_AUDIT_DRIFT_INTERVAL"):
        value = config[key]
        report[key.lower()] = value if re.fullmatch(r"[0-9]+(ms|s|m|h|d)", value) else UNKNOWN
    cron = config["WORKSPACE_AUDIT_SCHEDULE_CRON"].strip()
    report["workspace_audit_schedule_cron"] = ("NOT_CONFIGURED" if not cron else cron
        if re.fullmatch(r"[0-9*/?, L#W-]{1,100}", cron) else UNKNOWN)

    def flag_condition(*flags):
        values = [report[flag] for flag in flags]
        return UNKNOWN if UNKNOWN in values else all(value == "true" for value in values)

    audit_enabled = flag_condition("console_enabled", "workspace_enabled", "workspace_audit_enabled")
    projects = flag_condition("workspace_projects_enabled")
    if audit_enabled == UNKNOWN or projects == UNKNOWN or alerts == UNKNOWN:
        project_alerts = UNKNOWN
    else:
        project_alerts = audit_enabled and projects and alerts == "project"
    report["workspace_audit_condition"] = audit_enabled
    report["background_worker_configured"] = flag_condition(
        "console_enabled", "workspace_enabled", "workspace_audit_enabled", "workspace_audit_auto_start")
    report["project_alerts_condition"] = project_alerts
    report["email_delivery_configured"] = flag_condition("workspace_alerts_email_enabled")
    report["email_delivery_readiness"] = UNKNOWN
    report["ocr_configured"] = (UNKNOWN if report["workspace_assets_enabled"] == UNKNOWN else
                                report["workspace_assets_enabled"] == "true" and bool(config["AI_SIDECAR_BASE_URL"].strip()))
    report["ocr_readiness"] = UNKNOWN
    app_nav = flag_condition("app_nav_enabled")
    console_mode = report["console_mode"]
    report["project_alert_api_condition"] = (UNKNOWN if UNKNOWN in (app_nav, project_alerts, console_mode)
                                             else app_nav and project_alerts and console_mode == "workspace")
    if follow == UNKNOWN or (version and not VERSION.fullmatch(version)):
        return emit(args, report, UNKNOWN, "UNSUPPORTED_CONFIGURATION_VALUE", 4)
    mode = ("CONFLICT" if version else "FOLLOW_ACTIVATION") if follow == "true" else ("PINNED" if version else "DISABLED")
    report["serving_mode"] = mode

    sql = Path(__file__).with_suffix(".sql").read_text()
    try:
        result = subprocess.run(
            client + ["-X", "-qAtw", "--set=ON_ERROR_STOP=1", "--set=VERBOSITY=sqlstate",
                      f"--set=version={version}", f"--set=mode={mode}",
                      f"--set=deep={'on' if args.deep else 'off'}", "-f", "-"],
            input=sql, capture_output=True, encoding="utf-8", errors="replace", timeout=80 if args.deep else 20,
            env={**os.environ, "PGCONNECT_TIMEOUT": "5", "LC_ALL": "C"},
        )
    except (OSError, subprocess.TimeoutExpired):
        return emit(args, report, UNKNOWN, "DATABASE_CLIENT_UNAVAILABLE_OR_TIMED_OUT", 4)
    if result.returncode:
        # Stderr may include libpq connection details. Only consume the SQLSTATE.
        state = re.search(r"\b(?:ERROR|FATAL):\s+([0-9A-Z]{5})\b", result.stderr)
        reasons = {"42501": "DATABASE_PERMISSION_DENIED", "57014": "DATABASE_QUERY_TIMED_OUT",
                   "55P03": "DATABASE_LOCK_TIMED_OUT", "42P01": "DATABASE_SCHEMA_UNSUPPORTED",
                   "42703": "DATABASE_SCHEMA_UNSUPPORTED"}
        reason = reasons.get(state[1], "DATABASE_QUERY_FAILED") if state else "DATABASE_UNAVAILABLE_OR_QUERY_FAILED"
        return emit(args, report, UNKNOWN, reason, 4)

    try:
        lines = result.stdout.splitlines()
        if len(lines) != (3 if args.deep else 1):
            raise ValueError
        values = {}
        for line in lines:
            values.update(json.loads(line))
        for key in IDENTIFIERS:
            if values.get(key) is not None:
                values[key] = version_for_report(values[key])
        report.update({key: values.get(key, UNKNOWN) for key in (*METADATA_FIELDS, *DEEP_FIELDS)})
    except (ValueError, TypeError, AttributeError):
        return emit(args, report, UNKNOWN, "DATABASE_REPORT_INVALID", 4)

    report["db_status"] = "VERIFIED"
    report["metadata_status"] = "VERIFIED" if report["metadata_exists"] else "NOT_CONFIGURED"
    resolved = report["resolved_catalog_version"]
    if args.app_state == "READY" and args.app_version and report["metadata_exists"]:
        report["db_application_version_match"] = "VERIFIED" if resolved == args.app_version else "FAILED"
    if mode == "CONFLICT":
        return emit(args, report, "FAILED", "PIN_AND_ACTIVATION_BOTH_CONFIGURED", 1)
    if (mode == "DISABLED" or (mode == "FOLLOW_ACTIVATION" and not report["latest_activated_version"])):
        report["catalog_availability"] = "NOT_CONFIGURED"
        if args.app_state == "READY":
            report["db_application_version_match"] = "FAILED"
            return emit(args, report, "FAILED", "APPLICATION_DATABASE_MISMATCH", 1)
        return emit(args, report, "NOT_CONFIGURED", "NO_CATALOG_SELECTED", 3)
    report["metadata_status"] = "VERIFIED" if report["metadata_exists"] else "FAILED"
    if not report["metadata_exists"]:
        report["catalog_availability"] = "FAILED"
        if args.app_state == "READY":
            report["db_application_version_match"] = "FAILED"
        return emit(args, report, "FAILED", "SELECTED_CATALOG_NOT_FOUND", 1)

    demo = isinstance(resolved, str) and resolved.startswith("demo-")
    report["catalog_origin"] = "DEMO" if demo else "USPTO_SYNC_EVIDENCE" if report["sync"] else UNKNOWN
    issues = []
    expected = report["import_records_loaded"]
    if not report["has_entries"]:
        issues.append("EMPTY_CATALOG")
    if report["import_records_read"] != report["import_records_filtered"] + report["import_records_merged"] + expected:
        issues.append("IMPORT_COUNTERS_DISAGREE")
    if report["source_file_count"] == 0:
        issues.append("MISSING_SOURCE_METADATA")
    if args.deep:
        if report["total_records"] != expected:
            issues.append("ENTRY_COUNT_DIFFERS_FROM_IMPORT")
        if report["eligible_records"] == 0:
            issues.append("NO_ELIGIBLE_RECORDS")
        if any(report[key] > 0 for key in (
            "missing_normalized_marks", "missing_class_information", "missing_status_information",
        )):
            issues.append("MISSING_REQUIRED_ENTRY_DATA")
    report["partial_import_indicators"] = issues if args.deep or issues else UNKNOWN
    report["import_completion"] = "FAILED" if issues else "VERIFIED" if args.deep else UNKNOWN

    if demo or issues or args.app_state in ("REFUSED", "DISABLED") or not report["pg_trgm_installed"]:
        report["catalog_availability"] = "FAILED"
        return emit(args, report, "FAILED", "DEMO_CATALOG" if demo else issues[0] if issues else "CATALOG_UNAVAILABLE", 1)
    if report["db_application_version_match"] == "FAILED":
        report["catalog_availability"] = "FAILED"
        return emit(args, report, "FAILED", "APPLICATION_DATABASE_MISMATCH", 1)
    if report["db_application_version_match"] == "VERIFIED":
        report["catalog_availability"] = "VERIFIED"
    if args.deep and report["catalog_availability"] == "VERIFIED":
        return emit(args, report, "VERIFIED", "DATABASE_INVENTORY_AND_OBSERVED_RUNTIME_AGREE", 0)
    return emit(args, report, UNKNOWN, "DEEP_OR_RUNTIME_EVIDENCE_MISSING", 2)


class ReadinessArgumentParser(argparse.ArgumentParser):
    def error(self, message):
        # argparse normally echoes invalid values and stray positional arguments.
        self.print_usage(sys.stderr)
        self.exit(2, "Invalid arguments. See --help.\n")


def main():
    parser = ReadinessArgumentParser(description=__doc__)
    parser.add_argument("--compose", action="store_true", help="use the running production Compose services")
    parser.add_argument("--env-file", default=str(ROOT / ".env"), help="Compose env file (only with --compose)")
    parser.add_argument("--deep", action="store_true", help="count rows and duplicate source identifiers")
    parser.add_argument("--json", action="store_true", help="emit one JSON object")
    parser.add_argument("--app-state", choices=("READY", "REFUSED", "DISABLED"), help="independently observed runtime state")
    parser.add_argument("--app-version", help="independently observed served catalog version")
    parser.add_argument("--app-ruleset-version", help="independently observed loaded ruleset version")
    args = parser.parse_args()
    if any(value and not VERSION.fullmatch(value) for value in (args.app_version, args.app_ruleset_version)):
        parser.error("invalid application evidence identifier")
    return run(args)


if __name__ == "__main__":
    sys.exit(main())
