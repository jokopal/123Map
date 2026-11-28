# Spike R-1 (throwaway): GDAL + PROJ for Android.
# Derives from the main build image (docker/android.Dockerfile, built by `docker compose build build`)
# and adds the NDK plus the host tools needed for the cross build and for the
# linux-x86_64 functional proof build.
ARG BASE_IMAGE=123map-android-build
FROM ${BASE_IMAGE}

# NDK r27c (27.2.12479018). Host toolchain: CMake/Ninja for PROJ+GDAL, sqlite3 CLI
# (PROJ generates proj.db at build time), SWIG + ant for GDAL's Java bindings,
# build-essential for the native linux-x86_64 proof build.
RUN apt-get update \
    && apt-get install -y --no-install-recommends \
       build-essential cmake ninja-build swig ant sqlite3 python3 file xz-utils pkg-config zlib1g-dev \
    && rm -rf /var/lib/apt/lists/*

ENV ANDROID_NDK_VERSION=27.2.12479018
RUN yes | sdkmanager --install "ndk;${ANDROID_NDK_VERSION}" > /dev/null
ENV ANDROID_NDK_HOME=/opt/android-sdk/ndk/${ANDROID_NDK_VERSION}

WORKDIR /work
