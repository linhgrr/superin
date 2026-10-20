"""Every Kotlin test that has a web counterpart file keeps its title there, or says why not.

A web test file names the Kotlin test it ports in a comment (`// TodoFilterTest.kt`); the shell's
web files, named after controllers rather than ViewModels, are paired in SHELL_PAIRS instead.
For each pair, every backtick title in the Kotlin file must be a `test("…")` / `it("…")` title in
one of its web files, or a line of parity_exceptions.txt: `KotlinFile: title — reason`.
An exception whose title is no longer missing fails too, so the file never outgrows the gaps.
Kotlin test files no web file pairs with are not checked.
"""

import re
import sys
from collections import defaultdict
from pathlib import Path

EXCEPTIONS = Path(__file__).with_name("parity_exceptions.txt")

# Kotlin test file -> its web counterparts under web/src, where no comment names it.
SHELL_PAIRS = {
    "ActivityPresentationTest.kt": ["shell/activity/activityPresentation.test.ts"],
    "ActivityViewModelTest.kt": ["shell/activity/ActivityController.test.ts"],
    "AppDetailSheetTest.kt": ["shell/store/detail.test.ts", "shell/store/storeLogic.test.ts"],
    "AppEntryConformanceTest.kt": ["apps/registry.test.ts"],
    "AppStatusTest.kt": ["shell/store/storeLogic.test.ts"],
    "AppsScreenTest.kt": ["shell/store/appsLayout.test.ts"],
    "BillingViewModelTest.kt": ["shell/billing/EntitlementController.test.ts"],
    "ChatPresentationTest.kt": ["shell/chat/presentation.test.ts"],
    "ChatViewModelTest.kt": ["shell/chat/ChatController.test.ts"],
    "FeaturedCardTest.kt": ["shell/store/storeView.test.ts"],
    "FirstAppsScreenTest.kt": ["shell/store/firstApps.test.ts"],
    "InstallMomentTest.kt": ["shell/store/InstallMoment.test.ts"],
    "InstalledAppsTest.kt": ["shell/store/storeLogic.test.ts"],
    "NotificationsViewModelTest.kt": ["shell/store/NotificationsController.test.ts"],
    "ProfileScreenTest.kt": ["shell/billing/plan.test.ts", "shell/profile/ProfileController.test.ts"],
    "ShellNavigationTest.kt": ["shell/navigation.test.ts"],
    "StoreActionTest.kt": ["shell/store/storeLogic.test.ts"],
    "StoreScreenTest.kt": ["shell/store/storeView.test.ts"],
    "StoreSearchTest.kt": ["shell/store/search.test.ts"],
    "StoreViewModelTest.kt": ["shell/store/StoreController.test.ts"],
}

_KT_TITLE = re.compile(r"fun\s+`([^`]+)`")
_WEB_TITLE = re.compile(r"\b(?:test|it)(?:\.\w+)?\(\s*([\"'`])((?:\\.|(?!\1).)*)\1", re.S)
_WEB_NAMES = re.compile(r"(?://|/\*).*?(\w+Test\.kt)")


def kotlin_tests(repo: Path) -> dict[str, list[str]]:
    files = [*repo.glob("app/src/test/**/*Test.kt"), *repo.glob("apps/*/ui/src/test/**/*Test.kt")]
    out: dict[str, list[str]] = {}
    for f in files:
        if f.name in out:
            raise ValueError(f"two Kotlin test files named {f.name}: pair them by path first")
        out[f.name] = _KT_TITLE.findall(f.read_text(encoding="utf-8"))
    return out


def web_pairs(repo: Path, shell_pairs: dict[str, list[str]]) -> dict[str, set[str]]:
    """Kotlin test file name -> every web test title in the files paired with it."""
    web = repo / "web/src"
    titles = {
        f: {re.sub(r"\\(.)", r"\1", m[1]) for m in _WEB_TITLE.findall(f.read_text(encoding="utf-8"))}
        for f in web.rglob("*.test.ts*")
    }
    pairs: dict[str, set[str]] = defaultdict(set)
    for f, ts in titles.items():
        for name in set(_WEB_NAMES.findall(f.read_text(encoding="utf-8"))):
            pairs[name] |= ts
    for name, rels in shell_pairs.items():
        for rel in rels:
            pairs[name] |= titles[web / rel]
    return pairs


def read_exceptions(path: Path) -> set[tuple[str, str]]:
    out = set()
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        file, _, rest = line.partition(": ")
        title, sep, reason = rest.rpartition(" — ")
        if not sep or not reason.strip():
            raise ValueError(f"{path.name}: not 'KotlinFile: title — reason': {line}")
        out.add((file, title))
    return out


def check_parity(repo: Path, exceptions: set[tuple[str, str]], shell_pairs=SHELL_PAIRS) -> list[str]:
    kotlin = kotlin_tests(repo)
    missing = {
        (name, title)
        for name, web_titles in web_pairs(repo, shell_pairs).items()
        if name in kotlin
        for title in kotlin[name]
        if title not in web_titles
    }
    out = [f"{f}: {t}" for f, t in sorted(missing - exceptions)]
    out += [f"stale exception, drop it: {f}: {t}" for f, t in sorted(exceptions - missing)]
    return out


def main() -> None:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    problems = check_parity(Path("."), read_exceptions(EXCEPTIONS))
    for p in problems:
        print(f"PARITY: {p}")
    if problems:
        print(f"port the test to web, or add 'KotlinFile: title — reason' to {EXCEPTIONS.as_posix()}")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
