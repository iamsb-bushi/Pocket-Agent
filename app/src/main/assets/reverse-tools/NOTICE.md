# Embedded reverse-engineering libraries

JADX core/dex-input 1.5.1: https://github.com/skylot/jadx/tree/v1.5.1 (Apache-2.0; JADX-LICENSE.txt).
Apktool lib 2.11.1: https://github.com/iBotPeaches/Apktool/tree/v2.11.1 (Apache-2.0 and bundled dependency notices; APKTOOL-LICENSE.txt).
Google smali/baksmali/dexlib2 3.0.9: https://github.com/google/smali/tree/3.0.9 (BSD-3-Clause and component notices, SMALI-NOTICE.txt; upstream LICENSE points to third_party/NOTICE).
All are pinned Maven dependencies. Android adaptation is the OpenCode Phone wrapper, separate worker, workspace validation and existing ARM64 aapt2 selection; no upstream tool is renamed as an invented implementation.
Transitives include Guava (Apache-2.0), SLF4J (MIT), Gson (Apache-2.0), ANTLR (BSD), Commons (Apache-2.0), SnakeYAML (Apache-2.0), kxml2/XML Pull (BSD/public domain). Original copyrights and dependency license texts available in the referenced upstream notices and Gradle sources.
