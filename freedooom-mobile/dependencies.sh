# Fetch pinned runtime artifacts without requiring a Gradle installation.
mkdir -p build/deps
deps=(webkit pair collection-1.2.0 guava-33.3.1-android failureaccess-1.0.2 exifinterface-1.3.6)
media=(common container datasource decoder extractor database exoplayer exoplayer-dash exoplayer-hls)
deps+=("${media[@]/#/media3-}")
runtime=("${deps[@]/#/build/deps/}")
runtime=("${runtime[@]/%/.jar}")
(
  cd build/deps
  fetch() {
    local path="$1" name="$2" digest="$3" base=https://dl.google.com/dl/android/maven2
    if [[ $path == com/* ]]; then base=https://repo.maven.apache.org/maven2; fi
    if ! echo "$digest  $name" | sha256sum --check --status 2>/dev/null; then
      curl -fsSL --retry 2 --max-time 90 "$base/$path" -o "$name"
      echo "$digest  $name" | sha256sum --check --status
    fi
    if [[ $name == *.aar ]]; then unzip -p "$name" classes.jar > "${name%.aar}.jar"; fi
  }
  fetch_androidx() {
    fetch "androidx/$1" "$2.aar" "$3"
  }
  fetch_androidx webkit/webkit/1.12.1/webkit-1.12.1.aar webkit 18a0a51ad129e0c8563f031d46c8a7e61169f56ae84e562a0d75686941262111
  fetch_androidx core/core/1.13.1/core-1.13.1.aar core 2c27de199535675005553066597a4b20fa1eea7c228ab4ef6b32b5fe39ca1f59
  unzip -oq core.jar androidx/core/util/Pair.class
  jar cf pair.jar androidx/core/util/Pair.class
  fetch androidx/collection/collection/1.2.0/collection-1.2.0.jar collection-1.2.0.jar 16d77e8c443fa55fe9a6074d00445d520ca5c9f913cefdbf4828356255214e42
  fetch_androidx exifinterface/exifinterface/1.3.6/exifinterface-1.3.6.aar exifinterface-1.3.6 1804105e9e05fdd8f760413bad5de498c381aa329f4f9d94c851bc891ac654c6
  fetch com/google/guava/guava/33.3.1-android/guava-33.3.1-android.jar guava-33.3.1-android.jar 2c3e41d1b380f2044d257947a3aa82dabf3ae4b978622745254aa18b6cf89ab0
  fetch com/google/guava/failureaccess/1.0.2/failureaccess-1.0.2.jar failureaccess-1.0.2.jar 8a8f81cf9b359e3f6dfa691a1e776985c061ef2f223c9b2c80753e1b458e8064
  media3() {
    fetch_androidx "media3/media3-$1/1.6.1/media3-$1-1.6.1.aar" "media3-$1" "$2"
  }
  media3 common e92ea840d61c60154c28a8ec7003dbd569cd0e570792085bd175125728dccdaf
  media3 container 6b0b1e38875c2f2ac4efb3dcc02bb03bd031f4fe6763b624a4db66ac34338b36
  media3 datasource 440195cd5ebca949f5e9a6a67341471a9b376ea8cccb95d990f126d462390603
  media3 decoder c4bbb24cd4b73ec2f03b748f57d843fae619fb28be8b689a407532a7477c26bf
  media3 extractor eb882e90cfb0f3435fbbefafc69faff164dcf11b4c353d776443add90ac258b8
  media3 database 13bf4ccce6bc9e8ef8e04a62e90fa6c1589b89bee8633f0db9f61ae2c23f6ef6
  media3 exoplayer 5310778771e37b0c26b418de72e1cd04f676125b82db22fb6054343277cf4263
  media3 exoplayer-dash 962681941c66c8bbae5040e1d0c9922200db883cfea4d19fb91ba75c5cd97a60
  media3 exoplayer-hls cea9f827c5216d6e31d542bf39f6d21493a7b76cb0dcea85823a4f06cfa99881
)
