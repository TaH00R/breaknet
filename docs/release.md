# release and installation

java 21 is required. maven is only required to build from source.

## build and package

```sh
mvn clean verify
python scripts/package.py
```

this produces a portable jar, linux and macos tar archives, a windows zip and `SHA256SUMS` in `dist/`.

## run a release archive

download a release archive after it has been published, verify its sha256 against `SHA256SUMS`, and extract it into a directory you own. keep the launcher next to `breaknet.jar`.

linux and macos:

```sh
./breaknet --version
./breaknet proxy --target http://127.0.0.1:8080 --dashboard
```

windows (powershell):

```powershell
.\breaknet.cmd --version
.\breaknet.cmd proxy --target http://127.0.0.1:8080 --dashboard
```

the portable alternative is `java -jar breaknet.jar --version`. you can add the extracted directory to your user path yourself. uninstall by removing the extracted directory after moving any user-created files you want to keep.

## publish

review the license decision, test results, security limitations and github actions checks before tagging. no project license was present in the uploaded repository; choose one before advertising the project as open source.

```sh
git tag -a v1.0.0 -m "BreakNet v1.0.0"
git push origin v1.0.0
```

the release workflow runs the three-platform ci matrix, builds artifacts, checks the tag and checksums, and creates a **draft** github release for manual review. publish the draft only after inspecting its assets. no release is published by these source changes alone.

## verification boundaries

this release preparation does not certify long-running stability or public deployment security. the management api is local-only and unauthenticated. see the reference and benchmark report for details.
