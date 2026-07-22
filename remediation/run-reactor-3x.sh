#!/bin/bash
cd /home/kwaqa/Jarvis/Jarvis2.0
for i in 1 2 3; do
  echo "===== REACTOR RUN $i START ====="
  timeout 1500 mvn clean verify -Dspotless.check.skip=true > remediation/logs/reactor-3x-run$i.log 2>&1
  ec=$?
  verdict=$(grep -E 'BUILD SUCCESS|BUILD FAILURE' remediation/logs/reactor-3x-run$i.log | tail -1 | sed -E 's/\x1b\[[0-9;]*m//g')
  echo "RUN$i EXIT=$ec VERDICT=$verdict"
  if [ $ec -ne 0 ]; then echo "RUN$i FAILED — stopping"; break; fi
done
echo "REACTOR_3X_DONE"
