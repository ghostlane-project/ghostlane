# Ghostlane on F-Droid

F-Droid builds the app from a tag of this repository, on its own machine, and
signs it with its own key. The recipe is [org.proofkit.app.yml](../fdroid/org.proofkit.app.yml).
`scripts/p6-tests/fdroid.sh` holds the recipe and the build to each other.

## Submit it, once

1. The recipe names `v1.0.568`. When a later release is out, put its number into
   `versionName`, `versionCode`, `commit`, `CurrentVersion` and
   `CurrentVersionCode`.
2. Sign up at <https://gitlab.com>.
3. Open <https://gitlab.com/fdroid/fdroiddata> and press **Fork**.
4. In your fork press **+** then **New file**. Name it
   `metadata/org.proofkit.app.yml`, paste the recipe, and commit to a new branch
   called `org.proofkit.app`.
5. Press **Create merge request**, pick the template **App inclusion**, tick its
   boxes and press **Create merge request**.
6. Wait for the pipeline. A red job says what failed; send its log to a developer.
7. Answer the reviewers in the merge request. The first review can take weeks.

## Updates

1. Nothing to press. F-Droid notices a new `v1.0.N` tag, adds a build and
   publishes it some days later.
2. Every release tag counts, whether or not GitHub marks it as a pre-release.
3. A change of the NDK or of how the core is built needs a merge request to
   `fdroiddata` with the same change as the recipe here.

## What differs from the build on the releases page

- No self-update: F-Droid installs updates.
- No closed module.
- No `crypt1` and `crypt2` keys, which are not in the repository: such links do
  not import, and the app says that this build cannot open them.
- Another signing key: a phone cannot update from one build to the other. It has
  to remove the app first, and its server lists go with it.
