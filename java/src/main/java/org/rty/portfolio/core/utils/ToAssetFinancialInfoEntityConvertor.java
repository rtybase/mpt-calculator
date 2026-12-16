package org.rty.portfolio.core.utils;

import java.time.Year;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.rty.portfolio.core.AssetFinancialInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ToAssetFinancialInfoEntityConvertor {
	private static final Logger LOGGER = LoggerFactory
			.getLogger(ToAssetFinancialInfoEntityConvertor.class.getSimpleName());

	private static final int DEFAULT_REGIME_INDEX = -1;
	private static final int DEFAULT_MAX_DAYS_TOLERANCE = 13;
	private static final int SPECIFIC_MAX_DAYS_TOLERANCE = 43;
	private static final Map<Integer, Set<Date>> STANDARD_QUARTER_ENDS = generateEndOfQuarterDates();

	private static final String ASSET_NAME_COLUMN = "Symbol";
	private static final String DATE_COLUMN = "Quarterly Ending:";
	private static final String TOTAL_CURRENT_ASSETS_COLUMN = "Total Current Assets";
	private static final String TOTAL_CURRENT_LIABILITIES_COLUMN = "Total Current Liabilities";
	private static final String TOTAL_ASSETS_COLUMN = "Total Assets";
	private static final String TOTAL_LIABILITIES_COLUMN = "Total Liabilities";
	private static final String TOTAL_EQUITY_COLUMN = "Total Equity";
	private static final String NET_CASH_FLOW_OPERATING_COLUMN = "Net Cash Flow-Operating";
	private static final String CAPITAL_EXPENDITURES_COLUMN = "Capital Expenditures";
	private static final String SHARE_ISSUED_COLUMN = "Share Issued";

	private final boolean shouldDivideBy1000;
	private final Map<String, Integer> endOfQuarterRegimesByAsset;

	private int assetNameColumnIndex;
	private int dateColumnIndex;
	private int totalCurrentAssetsColumnIndex;
	private int totalCurrentLiabilitiesColumnIndex;
	private int totalAssetsColumnIndex;
	private int totalLiabilitiesColumnIndex;
	private int totalEquityColumnIndex;
	private int netCashFlowOperatingColumnIndex;
	private int capitalExpendituresColumnIndex;
	private int shareIssuedColumnIndex;

	public ToAssetFinancialInfoEntityConvertor(boolean shouldDivideBy1000,
			Map<String, Integer> endOfQuarterRegimesByAsset) {
		this.shouldDivideBy1000 = shouldDivideBy1000;
		this.endOfQuarterRegimesByAsset = Objects.requireNonNull(endOfQuarterRegimesByAsset,
				"endOfQuarterRegimesByAsset must not be null!");
		resetIndexes();
	}

	public void updateHeadersFrom(String inputFile, String[] headerLine) {
		resetIndexes();
		final List<String> headers = Arrays.asList(headerLine);

		// mandatory
		assetNameColumnIndex = headers.indexOf(ASSET_NAME_COLUMN);
		dateColumnIndex = headers.indexOf(DATE_COLUMN);
		totalCurrentAssetsColumnIndex = headers.indexOf(TOTAL_CURRENT_ASSETS_COLUMN);
		totalCurrentLiabilitiesColumnIndex = headers.indexOf(TOTAL_CURRENT_LIABILITIES_COLUMN);
		totalAssetsColumnIndex = headers.indexOf(TOTAL_ASSETS_COLUMN);
		totalLiabilitiesColumnIndex = headers.indexOf(TOTAL_LIABILITIES_COLUMN);
		totalEquityColumnIndex = headers.indexOf(TOTAL_EQUITY_COLUMN);
		netCashFlowOperatingColumnIndex = headers.indexOf(NET_CASH_FLOW_OPERATING_COLUMN);
		capitalExpendituresColumnIndex = headers.indexOf(CAPITAL_EXPENDITURES_COLUMN);

		// optional
		shareIssuedColumnIndex = headers.indexOf(SHARE_ISSUED_COLUMN);

		if (!DataHandlingUtil.allPositive(assetNameColumnIndex, dateColumnIndex, totalCurrentAssetsColumnIndex,
				totalCurrentLiabilitiesColumnIndex, totalAssetsColumnIndex, totalLiabilitiesColumnIndex,
				totalEquityColumnIndex, netCashFlowOperatingColumnIndex, capitalExpendituresColumnIndex)) {
			throw new IllegalArgumentException(String.format("Not all the headers are defined in '%s'!", inputFile));
		}

		warnIfColumnNotDefined(shareIssuedColumnIndex, SHARE_ISSUED_COLUMN);
	}

	public String assetNameFrom(String[] line) {
		return line[assetNameColumnIndex].trim();
	}

	public AssetFinancialInfo toEntity(String assetName, String[] line) {
		final Date date = toDate(assetName, line);

		return new AssetFinancialInfo(assetName, date,
				divideBy1000IfNeeded(ToEntityConvertorsUtil.valueOrDefaultFrom(line, totalCurrentAssetsColumnIndex, null)),
				divideBy1000IfNeeded(ToEntityConvertorsUtil.valueOrDefaultFrom(line, totalCurrentLiabilitiesColumnIndex, null)),
				divideBy1000IfNeeded(ToEntityConvertorsUtil.valueOrDefaultFrom(line, totalAssetsColumnIndex, null)),
				divideBy1000IfNeeded(ToEntityConvertorsUtil.valueOrDefaultFrom(line, totalLiabilitiesColumnIndex, null)),
				divideBy1000IfNeeded(ToEntityConvertorsUtil.valueOrDefaultFrom(line, totalEquityColumnIndex, null)),
				divideBy1000IfNeeded(ToEntityConvertorsUtil.valueOrDefaultFrom(line, netCashFlowOperatingColumnIndex, null)),
				divideBy1000IfNeeded(alwaysNegative(ToEntityConvertorsUtil.valueOrDefaultFrom(line, capitalExpendituresColumnIndex, null))),

				// never divided by 1000!
				ToEntityConvertorsUtil.valueOrDefaultFrom(line, shareIssuedColumnIndex, null)) ;
	}

	private Double divideBy1000IfNeeded(Double val) {
		if (val == null) {
			return null;
		}

		if (shouldDivideBy1000) {
			return val / 1000D;
		}

		return val;
	}

	private Double alwaysNegative(Double val) {
		if (val == null) {
			return null;
		}

		if (val > 0) {
			return -val;
		}

		return val;
	}

	private Date toDate(String assetName, String[] line) {
		final String strDate = line[dateColumnIndex].trim();

		if (strDate.isEmpty()) {
			throw new IllegalArgumentException(String.format("Empty date found!"));
		}

		final Date parsedDate = DatesAndSetUtil.toDate(strDate, DatesAndSetUtil.EPS_DATE_FORMAT);
		final Optional<Date> correctedDate = findClosestEndOfQuarterDate(assetName, parsedDate);

		if (correctedDate.isPresent()) {
			if (!correctedDate.get().equals(parsedDate)) {
				LOGGER.info("Using corrected date '{}' instead of '{}' for '{}'.",
						DatesAndSetUtil.dateToStr(correctedDate.get()),
						DatesAndSetUtil.dateToStr(parsedDate),
						assetName);

				return correctedDate.get();
			}

		} else {
			LOGGER.warn("No standard quarter end date for '{}' at '{}' found.",
					assetName,
					DatesAndSetUtil.dateToStr(parsedDate));
		}

		return parsedDate;
	}

	private Optional<Date> findClosestEndOfQuarterDate(String assetName, Date forDate) {
		final Integer reportingRegime = endOfQuarterRegimesByAsset.get(assetName);

		if (reportingRegime != null) {
			final Set<Date> regimeSpecificQuarterDates = STANDARD_QUARTER_ENDS.get(reportingRegime);

			if (regimeSpecificQuarterDates != null) {
				return DatesAndSetUtil.findClosestDate(forDate, regimeSpecificQuarterDates,
						SPECIFIC_MAX_DAYS_TOLERANCE);

			}

			LOGGER.warn("Undefined end-of-quarter reporting regime index '{}' for '{}'.", reportingRegime, assetName);
		}

		return DatesAndSetUtil.findClosestDate(forDate, STANDARD_QUARTER_ENDS.get(DEFAULT_REGIME_INDEX),
				DEFAULT_MAX_DAYS_TOLERANCE);
	}

	private void resetIndexes() {
		assetNameColumnIndex = -1;
		dateColumnIndex = -1;
		totalCurrentAssetsColumnIndex = -1;
		totalCurrentLiabilitiesColumnIndex = -1;
		totalAssetsColumnIndex = -1;
		totalLiabilitiesColumnIndex = -1;
		totalEquityColumnIndex = -1;
		netCashFlowOperatingColumnIndex = -1;
		capitalExpendituresColumnIndex = -1;
		shareIssuedColumnIndex = -1;
	}

	private static void warnIfColumnNotDefined(int columnIndex, String columnName) {
		if (columnIndex < 0) {
			LOGGER.warn("'{}' column is not defined!", columnName);
		}
	}

	private static Map<Integer, Set<Date>> generateEndOfQuarterDates() {
		final Set<Date> regime1Dates = new HashSet<>();
		final Set<Date> regime2Dates = new HashSet<>();
		final Set<Date> regime3Dates = new HashSet<>();
		final Set<Date> allReginesdates = new HashSet<>();

		final Map<Integer, Set<Date>> result = new HashMap<>();

		final int startYear = Year.now().minusYears(20L).getValue();
		final int endYear = Year.now().plusYears(1L).getValue();

		for (int year = startYear; year <= endYear; year++) {
			regime1Dates.add(dateFrom(year, 1, 31));
			regime1Dates.add(dateFrom(year, 4, 30));
			regime1Dates.add(dateFrom(year, 7, 31));
			regime1Dates.add(dateFrom(year, 10, 31));

			regime2Dates.add(dateFrom(year, 2, 28));
			regime2Dates.add(dateFrom(year, 5, 31));
			regime2Dates.add(dateFrom(year, 8, 31));
			regime2Dates.add(dateFrom(year, 11, 30));

			regime3Dates.add(dateFrom(year, 3, 31));
			regime3Dates.add(dateFrom(year, 6, 30));
			regime3Dates.add(dateFrom(year, 9, 30));
			regime3Dates.add(dateFrom(year, 12, 31));
		}

		allReginesdates.addAll(regime1Dates);
		allReginesdates.addAll(regime2Dates);
		allReginesdates.addAll(regime3Dates);

		result.put(1, Set.copyOf(regime1Dates));
		result.put(2, Set.copyOf(regime2Dates));
		result.put(3, Set.copyOf(regime3Dates));
		result.put(DEFAULT_REGIME_INDEX, Set.copyOf(allReginesdates));

		return Map.copyOf(result);
	}

	private static Date dateFrom(int year, int month, int day) {
		return new Date(year - 1900, month - 1, day);
	}
}
