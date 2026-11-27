# Se place dans le dossier du script, quel que soit le répertoire d'appel
Set-Location $PSScriptRoot

# Console en UTF-8 pour afficher correctement les accents des logs (sinon "├ëCHEC" au lieu de "ÉCHEC")
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

java "-Dlogging.level.fr.gouv.ans=DEBUG" `
     "-Dstdout.encoding=UTF-8" `
     "-Dstderr.encoding=UTF-8" `
     "-Dspring.config.location=file:config-prod/application-local.yml" `
     "-Djavax.net.ssl.trustStore=config-prod/truststore.p12" `
     "-Djavax.net.ssl.trustStorePassword=changeit" `
     "-Djavax.net.ssl.trustStoreType=PKCS12" `
     -jar target\psc-esante-proxy-example-0.0.3-SNAPSHOT.jar