#!/bin/bash
set -o pipefail
set -ue

export FOLDER_FOR_SECTOR_FILES="./data_to_load_sectors"
export FOLDER_FOR_PRICE_FILES="./data_to_load_prices"
export FOLDER_FOR_DIVIDEND_FILES="./data_to_load_dividends"
export FOLDER_FOR_EPS_FILES="./data_to_load_eps"
export FOLDER_FOR_EARNINGS_FILES="./data_to_load_earnings"
export FOLDER_FOR_N_GAAP_EPS_FILES="./data_to_load_n_gaap_eps"
export FOLDER_FOR_FSCORE_FILES="./data_to_load_fscore"
export FOLDER_FOR_FINANCE_FILES="./data_to_load_finance"
export FOLDER_FOR_FINANCE_FILES_S_AL="./data_to_load_finance-s-al"
export JCACHE_FOLDER="./jcache"
export TEMP_FOLDER="./temp"