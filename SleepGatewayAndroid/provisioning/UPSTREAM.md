# Espressif Android provisioning library

Source: https://github.com/espressif/esp-idf-provisioning-android
Revision: `dfd3ce489b0881f0a8cedbccc9a9b1ea6f9b8a90`.
The original license is in `UPSTREAM_LICENSE`.

Local changes: removed log statements that printed Wi-Fi passwords and the
proof-of-possession value, updated the protobuf Gradle plugin for the Android
Gradle plugin used by this project, and removed project-level repositories.
This app includes the generated Java lite sources (protoc 3.21.9) instead of running protoc during Gradle builds on non-ASCII Windows paths.
