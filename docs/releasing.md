---
title: Versions and releases
description: Which version is running, the test image on Docker Hub, and releasing the Android app.
---
# Versions and releases

## Which version is running

- **Website:** Settings → About shows the website's version and the server's. If the two commits
  differ, the browser is still showing an older copy of the website: reload the page.
- **Android app:** Settings → About shows the app's version and the version of each server your
  accounts are on.

Only signed-in people can see the server's version.

The version number is `anvilfitVersion` in `gradle.properties`. The server, the website and the app
all use it. Images built by GitHub Actions also show the commit they were built from.

## Automatic checks

Every push and pull request runs **CI** on GitHub Actions:

- the server and core tests;
- the website's tests, type checks and browser tests;
- the Android app's build (debug and release), lint and unit tests;
- dependency advisories and CodeQL code scanning.

The debug APK from each run can be downloaded from the run's page for 5 days.

## Test image on Docker Hub

Each commit on `main` that passes CI is pushed to Docker Hub as `tuxfoo/anvilfit:dev`, and also as
`tuxfoo/anvilfit:dev-<commit>`. These images are for testing. Nothing is tagged `latest` or as a
release yet.

The workflow needs two repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `DOCKERHUB_USERNAME` | The Docker Hub account that owns `tuxfoo/anvilfit` |
| `DOCKERHUB_TOKEN` | A Docker Hub access token with Read, Write & Delete access |

Without them, the workflow skips the push and says why. After pushing, it also updates the
repository's overview on Docker Hub from `docker/DOCKERHUB.md`. That needs the Delete permission on
the token; with a Read & Write token the images are still pushed, and only the overview step fails.

To push without waiting for a commit, open **Actions → Docker image (dev) → Run workflow** on GitHub.

To use the image, see [Install a server](install.md).

## Releasing the Android app

1. Set `anvilfitVersion` in `gradle.properties`, for example `0.2.0`, and push it to `main`.
2. Push a tag: `v0.2.0` for a release, or `v0.2.0-dev.1` for a test build (shown as a pre-release).
3. The **Android release** workflow runs the server and app tests again. It then builds a signed APK
   and attaches it to a GitHub release, with its SHA-256 checksum.

The tag has to match `anvilfitVersion`. The app's version code comes from the tag, so it always rises:
`v0.2.0-dev.1` is 20001 and `v0.2.0` is 20099.

### The signing key

Android only installs an update signed with the same key as the installed app. Keep the key and its
passwords somewhere safe: if they are lost, nobody can update existing installs.

Create the key once, on your own machine:

```sh
keytool -genkeypair -keystore anvilfit-release.jks -alias anvilfit -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 anvilfit-release.jks > anvilfit-release.jks.b64
```

Then add these repository secrets:

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | The contents of `anvilfit-release.jks.b64` |
| `ANDROID_KEYSTORE_PASSWORD` | The keystore password |
| `ANDROID_KEY_ALIAS` | `anvilfit`, or the alias you chose |
| `ANDROID_KEY_PASSWORD` | The key's password, if it differs from the keystore password |

Delete the `.b64` file afterwards. Store the `.jks` file in your backups, not in the repository.
