#!/usr/bin/env bash
# Compiles the replacement classes, then lays them over the original SKRtp jar.
set -e
mvn -B -q package
rm -rf merged && mkdir merged
(cd merged && unzip -q ../libs/SKRtp.jar)
cp -r target/classes/. merged/
rm -f SKRtp-dialog.jar
(cd merged && zip -qr ../SKRtp-dialog.jar .)
echo "Built SKRtp-dialog.jar"
