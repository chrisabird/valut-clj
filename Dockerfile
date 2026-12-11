# Vault - the Clojure/Polylith rewrite of the Magic collection manager.
#
# The database is NOT baked into this image: it is supplied at runtime by a
# volume mounted at /data, so the collection lives on the host and survives
# rebuilds. See docker-compose.yml.
#
# Build: docker build -t vault:latest .
# Multi-arch friendly: nothing here needs compiling beyond the Clojure
# dependency resolution, which runs on whatever platform builds it.

FROM eclipse-temurin:21-jre-noble AS build

# The Clojure CLI, fetched once so the layer is cached until deps.edn changes
# rather than on every source edit.
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl ca-certificates \
 && apt-get clean
RUN curl -fsSL https://github.com/clojure/brew-install/releases/latest/download/linux-install.sh | bash \
 && ln -s /usr/local/clojure/bin/clj /usr/local/bin/clj

WORKDIR /app
COPY deps.edn workspace.edn ./
COPY bases ./bases
COPY components ./components
COPY projects ./projects
COPY development ./development

# Resolve every dependency and compile the entry namespace up front, so the
# runtime never pays compile time.
RUN clj -e "(require 'vault.web.main 'vault.db.stats 'vault.db.legacy)"

FROM eclipse-temurin:21-jre-noble AS runtime

LABEL org.opencontainers.image.title="Vault" \
      org.opencontainers.image.description="Magic: The Gathering collection manager"

# Runs as an unprivileged user. UID 1000 is chosen to line up with the usual
# first host account, because a bind-mounted directory keeps its host
# ownership: the container can only write to /data if this UID owns it there.
# Override with compose's `user:` if your host account differs.
RUN useradd --uid 1000 --create-home --shell /usr/sbin/nologin vault \
 && mkdir -p /data && chown vault:vault /data

COPY --from=build /usr/local/clojure /usr/local/clojure
COPY --from=build /usr/local/bin/clj /usr/local/bin/clj
COPY --from=build /root/.m2 /root/.m2
COPY --from=build /app /app
COPY docker-entrypoint.sh /usr/local/bin/
RUN chmod +x /usr/local/bin/docker-entrypoint.sh

USER vault
WORKDIR /app
VOLUME ["/data"]
EXPOSE 8080

# Healthcheck with tools already in the image rather than installing curl:
# one less package, one less apt layer, and nothing to go wrong when the same
# Dockerfile is built for arm64 under emulation. /dev/tcp is a bash-ism, so
# the probe goes through bash, which the JRE image has.
HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET / HTTP/1.0\\r\\n\\r\\n' >&3 && head -1 <&3 | grep -q 200"]

ENTRYPOINT ["docker-entrypoint.sh"]

# One JVM, Jetty's thread pool handles concurrency; SQLite allows one writer
# at a time and the pool + busy_timeout serialise them (the original's
# single-worker gunicorn caveat is an artifact of that combination; one JVM
# is the Clojure answer to the same constraint).
CMD ["clj", "-M", "-m", "vault.web.main"]
