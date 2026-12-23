L='OPTIONAL{?i rdfs:label ?cn FILTER(lang(?cn)="zh-cn")} OPTIONAL{?i rdfs:label ?hs FILTER(lang(?hs)="zh-hans")} OPTIONAL{?i rdfs:label ?zh FILTER(lang(?zh)="zh")} OPTIONAL{?i rdfs:label ?ja FILTER(lang(?ja)="ja")}'
q(){ n=$1; body="$2"; for t in 1 2 3; do code=$(curl -sS -m 65 -w '%{http_code}' -G https://query.wikidata.org/sparql -H 'Accept: text/tab-separated-values' -A 'ime-lexicon-builder/1.0' --data-urlencode "query=SELECT DISTINCT ?ja ?zh ?cn ?hs ?n WHERE { $body wikibase:sitelinks ?n. $L }" -o z_$n.tsv 2>/dev/null); [ "$code" = 200 ] && break; rm -f z_$n.tsv; sleep $((t*4)); done; echo "$n $code $(wc -l < z_$n.tsv 2>/dev/null)"; }
export -f q; export L
{
for t in Q4830453 Q6881511 Q891723 Q507619 Q18043413 Q18534542 Q270791 Q1539532 Q216107 Q11661 Q210167 Q1058914 Q786820 Q131734 Q46970 Q249556 Q3957 Q123705 Q570116 Q46169 Q8502 Q845945 Q5393308 Q23413 Q23442 Q194195 Q1248784 Q3918 Q2360219 Q22698 Q11315 Q4989906 Q15243209 Q174782 Q23397 Q4022 Q12280 Q179049 Q50337 Q860861 Q728937 Q33506 Q483110; do echo "c_$t|?i wdt:P17 wd:Q17; wdt:P31 wd:$t;"; done
for o in Q622807 Q191633 Q177220 Q33999 Q10800557 Q82955 Q4610556 Q937857 Q10871364 Q488205 Q36180 Q2526255 Q36834 Q2405480 Q947873 Q28389 Q245068 Q5716684 Q18545066 Q13141064 Q10833314 Q13381863 Q39631 Q170790 Q1028181 Q42973 Q43845 Q901 Q3621491 Q11338576 Q841090 Q5322166; do echo "p_$o|?i wdt:P106 wd:$o; wdt:P27 wd:Q17;"; done
} | tr '\n' '\0' | xargs -0 -P 3 -I{} bash -c 'x="$1"; q "${x%%|*}" "${x#*|}"' _ {}
echo WD_DONE
