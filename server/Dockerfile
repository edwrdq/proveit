FROM alpine:3.22 AS get
ARG VERSION=0.43.3
ARG TARGETARCH
RUN apk add --no-cache curl unzip
WORKDIR /get
# PocketBase is not at 1.0 yet: read CHANGELOG.md before changing the version, run
# the tests, then take the new checksums from the download page on pocketbase.io.
RUN set -eu; \
    case "$TARGETARCH" in \
      amd64) sum=9e34bd66faa6fbb972d17964f980a47947c1f1e8175edaecc9ad02845f07f607 ;; \
      arm64) sum=003b7f6a7046bd6643df71cb9f467e452b64c0a57294ba84f71966e409a7e366 ;; \
    esac; \
    curl -fsSL -o pb.zip "https://ganigeorgiev.com/meta/pocketbase/pocketbase/download/v${VERSION}/pocketbase_${VERSION}_linux_${TARGETARCH}.zip"; \
    echo "$sum  pb.zip" | sha256sum -c; \
    unzip -q pb.zip pocketbase

FROM alpine:3.22
RUN apk add --no-cache ca-certificates && adduser -D -u 1000 proveit && mkdir /data && chown proveit /data
COPY --from=get /get/pocketbase /usr/local/bin/pocketbase
COPY pb_migrations /app/pb_migrations
COPY pb_hooks /app/pb_hooks
USER proveit
VOLUME /data
EXPOSE 8090
ENTRYPOINT ["pocketbase", "--dir=/data", "--hooksDir=/app/pb_hooks", "--migrationsDir=/app/pb_migrations"]
CMD ["serve", "--http=0.0.0.0:8090"]
