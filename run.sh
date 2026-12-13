#!/bin/sh
cd "$(dirname "$0")" || exit 1
exec java -Xmx1024m -cp "build/classes:lib/*" ctrmap.CtrmapMainframe "$@"
