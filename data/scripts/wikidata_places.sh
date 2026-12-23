# name, sparql body -> tsv
run(){ curl -sS -m 58 -G https://query.wikidata.org/sparql -H 'Accept: text/tab-separated-values' -A 'ime-lexicon-builder/1.0' --data-urlencode "query=$2" -o $1.tsv; echo "$1 $(wc -l < $1.tsv) $(head -c 80 $1.tsv | tr '\n' ' ')"; }
L='OPTIONAL{?i rdfs:label ?cn FILTER(lang(?cn)="zh-cn")} OPTIONAL{?i rdfs:label ?hs FILTER(lang(?hs)="zh-hans")} OPTIONAL{?i rdfs:label ?zh FILTER(lang(?zh)="zh")} OPTIONAL{?i rdfs:label ?ja FILTER(lang(?ja)="ja")}'
S='SELECT ?ja ?zh ?cn ?hs ?n WHERE'
run stations "$S { ?i wdt:P17 wd:Q17; wdt:P31/wdt:P279* wd:Q55488; wikibase:sitelinks ?n. $L }" &
run munis "$S { ?i wdt:P17 wd:Q17; wdt:P31/wdt:P279* wd:Q1054813; wikibase:sitelinks ?n. $L }" &
run brands "$S { ?i wdt:P17 wd:Q17; wdt:P31/wdt:P279* wd:Q4830453; wikibase:sitelinks ?n. FILTER(?n>=2) $L }" &
wait
run brands2 "$S { ?i wdt:P495 wd:Q17; wdt:P31 wd:Q431289; wikibase:sitelinks ?n. $L }" &
run people "$S { ?i wdt:P27 wd:Q17; wdt:P31 wd:Q5; wikibase:sitelinks ?n. FILTER(?n>=12) $L }" &
run places "$S { VALUES ?t {wd:Q123705 wd:Q570116 wd:Q46169 wd:Q8502 wd:Q845945 wd:Q5393308 wd:Q23413 wd:Q33506 wd:Q194195 wd:Q11315 wd:Q3918 wd:Q1248784 wd:Q22698 wd:Q16560 wd:Q177380 wd:Q40080} ?i wdt:P17 wd:Q17; wdt:P31 ?t; wikibase:sitelinks ?n. FILTER(?n>=2) $L }" &
wait
run surnames "$S { ?i wdt:P31/wdt:P279* wd:Q101352; wdt:P1705 ?nn. FILTER(lang(?nn)=\"ja\") ?i wikibase:sitelinks ?n. $L }"
