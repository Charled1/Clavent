#!/usr/bin/env bash
# Bu turda ne koşar: derle.sh apk | ekran | test. Çıktılar cikti/ içine konur, her adımdan sonra "sonuc" dalına yazılır.
set -uo pipefail
kod=0
case "$1" in
apk)
  bash .github/yer.sh
  # Deneme anahtarı: ilk derlemede üretilir, önbellekte kalır, depoya girmez.
  [ -f ci.jks ] || keytool -genkeypair -keystore ci.jks -storepass deneme1 -keypass deneme1 -alias ci -keyalg RSA -keysize 2048 -validity 3650 -dname CN=deneme
  printf 'storeFile=ci.jks\nstorePassword=deneme1\nkeyAlias=ci\nkeyPassword=deneme1\n' > keystore.properties
  ./gradlew compileReleaseKotlin :apivault:compileKotlin :browser:compileKotlin :mcp:compileKotlin --continue --console=plain || kod=1
  # Test kodunun hataları da aynı turda görünsün.
  ./gradlew :app:compileDebugUnitTestKotlin --continue --console=plain || kod=1
  [ $kod = 0 ] || exit 1 # derlenmedi, paketlemeye dakika harcanmaz
  # Makinenin belleği küçük: derleyiciler kapanır, sonra paketlenir. Lint uzun sürer, test adımında koşar.
  ./gradlew --stop; pkill -f KotlinCompileDaemon || true
  free -m; df -h . | tail -1
  ./gradlew :app:assembleRelease -x lintVitalRelease -x lintVitalAnalyzeRelease -x lintVitalReportRelease --max-workers=2 --console=plain || kod=1
  ./gradlew --stop
  cp app/build/outputs/apk/release/*.apk cikti/
  ;;
ekran) bash .github/ekran.sh || kod=1 ;;
test)
  bash native/beyin/build.sh host || exit 1
  bash scripts/fetch-robolectric.sh 14-robolectric-10818077-i7 15-robolectric-12650502-i7
  # Görünüm değiştiği için resimler yeniden çizilir; bakılıp kabul edilenler depoya girer.
  ./gradlew --max-workers=2 -PrequireBrain=true testDebugUnitTest :apivault:test :browser:test :mcp:test -Proborazzi.test.record=true --continue --console=plain || kod=1
  git status --porcelain app/src/test/screenshots | awk '{print $2}' | tar czf cikti/resimler.tgz -T -
  ./gradlew :app:lintVitalRelease --console=plain || kod=1
  find . -path '*/build/test-results/*' -name '*.xml' | tar czf cikti/testler.tgz -T -
  ;;
esac
exit $kod
