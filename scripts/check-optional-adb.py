"""Verify the optional FinAI suite from raw 'adb shell am instrument -w -r' logs."""

import argparse
from pathlib import Path
import re
import sys


EXPECTED = {
    "DemoRecordingControllerTest#record",
    "LiveAccountJourneyTest#realAccountJourney",
    "PendingInvoiceRecoveryTest#recoverValidatedDraftAndCompareFreshReading",
    "PayrollRecoveryTest#rereadComparePrintedFactsAndSaveExactlyOnce",
    "LivePdfGeminiTest#readsOneMultipageInvoiceWithThreeTaxRates",
    "LiveGeminiSmokeTest#readSyntheticMixedTaxDocuments",
    "LiveDirectCaptureTest#receiptsInvoicesAndPayrollSaveDirectly",
    "CommandProductPricingTest#liveGeminiDistinguishesSharedTotalAndUnitPriceWithoutLedgerWrites",
    "LiveSheetsAppearanceTest#applyAndRepeatPreserveTheSameWorkbookAndEveryExistingValue",
    "LiveSheetsCellDiagnosticsTest#inspectErrors",
    "LiveSheetsSingleWorkbookTest#inspectLinkedWorkbook",
    "LiveSheetsSingleWorkbookTest#oneTapUpdatesEverythingWithoutCreatingWorkbooks",
    "LiveCloudBackupSafeTest#createCurrentDataCopyWithoutRetentionOrRestore",
    "LiveSheetsRecoveryTest#migrationLocalesPersonalColumnsAndOwnership",
}


def passed_tests(path):
    # A failed assumption (-4) can still produce "OK" and a successful process exit.
    fields = {}
    running = None
    passed = []
    raw = path.read_text(encoding="utf-8")
    for line in raw.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, _, value = line.split(": ", 1)[1].partition("=")
            fields[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            status = int(line.split(": ", 1)[1])
            name = fields.get("class", "") + "#" + fields.get("test", "")
            fields.clear()
            if status == 1 and running is None:
                running = name
            elif status == 0 and running == name:
                passed.append(name)
                running = None
            else:
                raise ValueError(f"{path.name} · estado {status} en {name}")
    if (not passed or running is not None
            or not raw.rstrip().endswith("INSTRUMENTATION_CODE: -1")
            or raw.count("INSTRUMENTATION_CODE:") != 1
            or not re.search(rf"^OK \({len(passed)} tests?\)$", raw, re.MULTILINE)):
        raise ValueError(f"{path.name} · ejecución incompleta o recuento incorrecto")
    return passed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--managed", action="store_true", help="Exigir también la prueba de suscripción de Google Play")
    parser.add_argument("logs", nargs="+", type=Path)
    args = parser.parse_args()
    expected = EXPECTED.copy()
    if args.managed:
        expected.add("LiveManagedSubscriptionTest#verifyManagedChatAndScanOnIndependentBook")
    try:
        cases = [case for log in args.logs for case in passed_tests(log)]
    except (OSError, ValueError) as error:
        sys.exit(str(error))
    if len(cases) != len(set(cases)):
        sys.exit("Hay pruebas duplicadas. Usa una sola repetición de cada grupo.")
    missing = {"com.gastos.di." + name for name in expected} - set(cases)
    if missing:
        sys.exit("Faltan pruebas opcionales\n" + "\n".join(sorted(missing)))
    print(f"{len(expected)} pruebas opcionales superadas sin omisiones.")


if __name__ == "__main__":
    main()
