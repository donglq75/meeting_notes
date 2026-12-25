# Android release signing

- Application ID: `com.donglq.meetingnote`
- Upload key alias: `meetingnote-upload`
- The JKS is generated once by GitHub Actions and committed only as an AES-256-CBC encrypted file at `.signing/meetingnote-upload.jks.enc`.
- The plaintext JKS exists only during the CI job and is removed after the build.
- Repository secret required: `MEETINGNOTE_KEYSTORE_PASSWORD`.
- The same high-entropy password protects the JKS store/key and decrypts the encrypted JKS.
- Do not change or regenerate the key after the first signed APK has been installed by a tester. Keep a separate secure backup of the password and the encrypted key.
- Increase `versionCode` for every subsequent release; keep `applicationId` unchanged so Android can install updates over the previous version.
- Debug APK uses a different application ID (`com.donglq.meetingnote.debug`) and is not the update path for release builds.
