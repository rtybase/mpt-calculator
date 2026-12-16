#!/bin/bash
set -o pipefail
set -ue

source ./all_configs.sh

assets_lists=$1
assets_file=$2
include_s_al=${3:-"false"}

mkdir -p ${FOLDER_FOR_FINANCE_FILES}
mkdir -p ${FOLDER_FOR_FINANCE_FILES_S_AL}

> ${assets_file}

for list in ${assets_lists//,/ }
do
	echo "List: $list"
	python lists.py ${list} >> ${assets_file}
done

./download-finance.sh ${assets_file}
java -jar portfolio-0.0.1-SNAPSHOT.jar LoadAssetFinancialInfoToDbTask "-file=${FOLDER_FOR_FINANCE_FILES}"

if [ "${include_s_al}" == "true" ]; then
	./download-fin-s-al.sh ${assets_file}
	java -jar portfolio-0.0.1-SNAPSHOT.jar LoadAssetFinancialInfoToDbTask \
			"-div_1000=true" "-override=true" "-override_shares_only=true" \
			"-file=${FOLDER_FOR_FINANCE_FILES_S_AL}"
fi

python clean.py FIN-ONLY

rm -rf ${FOLDER_FOR_FINANCE_FILES}
rm -rf ${FOLDER_FOR_FINANCE_FILES_S_AL}