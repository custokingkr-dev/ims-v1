# The dashboard uses Node built-ins on Cloud Run. There are no application dependencies to install.
#
# Node rather than google/cloud-sdk:slim, which the other jobs use, because this one never calls gcloud:
# on Cloud Run it takes its token from the metadata server directly. That keeps the image ~50MB instead
# of ~1GB, which matters because pulling images is billed egress and this project has been bitten by
# exactly that before.
FROM node:22-alpine3.24@sha256:c61d3350ca158f233d0089b94230c2225bbad04cf25d7c7b9f7dd1a113ff8a75

# Refreshes the base image's runtime packages so a newly disclosed Alpine fix does not have to wait for
# the upstream Node image digest to be rebuilt. This is deliberately limited to upgrades from the signed
# repositories configured by the pinned base image.
#
# Deletes npm, which this image never uses and which was its entire application-library vulnerability
# surface.
#
# Nothing here has dependencies -- no package.json, no lockfile, no install step, only Node built-ins --
# so npm is dead weight that ships anyway because the base image bundles it. After bumping the base, all
# 16 remaining CVEs were npm's own transitive dependencies: tar, brace-expansion, sigstore, picomatch,
# ip-address. None of them is reachable by anything this container runs.
#
# release.sh builds without cache so every release fetches current signed Alpine package updates.
RUN apk upgrade --no-cache \
  && rm -rf /usr/local/lib/node_modules/npm /usr/local/bin/npm /usr/local/bin/npx

# Runs as an unprivileged user. The image ships one, and there is no reason for a read-only dashboard to
# be root.
USER node
WORKDIR /app

COPY --chown=node:node server.mjs panels.mjs cost.mjs auth.mjs security-config.mjs security-state.mjs query-budget.mjs ./
COPY --chown=node:node public ./public

# Cloud Run supplies PORT; the default matches local use so the same command works in both places.
ENV PORT=8080
ENV NODE_ENV=production
EXPOSE 8080

CMD ["node", "server.mjs"]
