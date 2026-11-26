ARG BUILDER_IMAGE=python:3.12-slim-bookworm
FROM ${BUILDER_IMAGE}
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        libfreetype6 libfontconfig1 fonts-dejavu-core libx11-6 libxext6 libxrender1 libxtst6 libxi6 libxrandr2 \
    && rm -rf /var/lib/apt/lists/*
