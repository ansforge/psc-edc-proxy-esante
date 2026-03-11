#!/bin/bash
#
# The MIT License
# Copyright © 2024-2026 Agence du Numérique en Santé (ANS)
#
# Permission is hereby granted, free of charge, to any person obtaining a copy
# of this software and associated documentation files (the "Software"), to deal
# in the Software without restriction, including without limitation the rights
# to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
# copies of the Software, and to permit persons to whom the Software is
# furnished to do so, subject to the following conditions:
#
# The above copyright notice and this permission notice shall be included in
# all copies or substantial portions of the Software.
#
# THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
# IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
# FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
# AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
# LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
# OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
# THE SOFTWARE.
#

set -e

# Import CA certificates from /certificates volume into the JVM truststore.
# Activated by setting USE_SYSTEM_CA_CERTS=1 and mounting a directory at /certificates.
if [ "${USE_SYSTEM_CA_CERTS}" = "1" ] && [ -d "/certificates" ]; then
    echo "Importing CA certificates from /certificates..."
    for cert in /certificates/*.crt /certificates/*.pem /certificates/*.cer; do
        [ -f "$cert" ] || continue
        alias=$(basename "$cert" | sed 's/\.[^.]*$//')
        echo "  Importing: $cert (alias: $alias)"
        keytool -import -noprompt -trustcacerts -alias "$alias" \
            -file "$cert" \
            -keystore /usr/app/truststore.jks \
            -storepass changeit 2>/dev/null \
          && echo "  OK" \
          || echo "  Skipped (already trusted or unsupported format)"
    done
fi

exec java \
    "-Dlogging.level.fr.gouv.ans=${LOG_LEVEL}" \
    "-Djavax.net.ssl.trustStore=/usr/app/truststore.jks" \
    "-Djavax.net.ssl.trustStorePassword=changeit" \
    "-Dspring.config.location=/usr/app/config/application.yml" \
    -jar /usr/app/psc-esante-proxy-example.jar
