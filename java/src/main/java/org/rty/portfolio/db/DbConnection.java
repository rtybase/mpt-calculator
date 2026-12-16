package org.rty.portfolio.db;

import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

import org.apache.commons.math3.util.Pair;
import org.rty.portfolio.core.AssetDividendInfo;
import org.rty.portfolio.core.AssetEpsInfo;
import org.rty.portfolio.core.AssetFinancialInfo;
import org.rty.portfolio.core.AssetNonGaapEpsInfo;
import org.rty.portfolio.core.AssetPriceInfo;
import org.rty.portfolio.core.AssetsCorrelationInfo;
import org.rty.portfolio.core.PortflioOptimalResults;
import org.rty.portfolio.core.PortfolioStatistics;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Preconditions;

public class DbConnection {
	private final Connection connection;
	private final LoadingCache<String, Integer> cache;
	private final DbManager manager;
	private final int internalId;

	DbConnection(DbManager manager, int internalId) throws Exception {
		this.internalId = internalId;
		this.manager = manager;
		this.connection = DriverManager.getConnection(manager.getConnectionString());
		this.cache = Caffeine.newBuilder()
				  .maximumSize(1000)
				  .build(this::queryDbForAssetIdFromName);
	}

	int getInternalId() {
		return internalId;
	}

	void shutdown() throws Exception {
		connection.close();
	}

	public void setAutoCommit(boolean autoCommitFlag) throws Exception {
		connection.setAutoCommit(autoCommitFlag);
	}

	public void commit() throws Exception {
		connection.commit();
	}

	public void close() throws Exception {
		manager.free(this);
	}

	/**
	 * Calculate averages, variance for each individual asset in DB.
	 * 
	 */
	public boolean applyAverages() throws Exception {
		boolean ret = false;

		try (CallableStatement cStmt = connection.prepareCall("{call usp_applyavg(?)}")) {
			cStmt.registerOutParameter(1, Types.INTEGER);
			cStmt.execute();

			int result = cStmt.getInt(1);
			if (result >= 0) {
				ret = true;
			}
		}

		return ret;
	}

	/**
	 * Attempts to resolve asset name to ID.
	 * 
	 */
	public Integer resolveAssetNameToId(String assetName) throws Exception {
		return cache.get(assetName);
	}

	/**
	 * Adds price records to DB.
	 * 
	 */
	public 	List<String> addBulkPrices(List<AssetPriceInfo> prices) throws Exception {
		final List<String> failedResults = new ArrayList<>(prices.size());
		final List<String> possiblyGoodResults = new ArrayList<>(prices.size());

		try (PreparedStatement pStmt = connection.prepareStatement(
				"INSERT INTO tbl_prices (fk_assetID, dbl_price, dbl_change, dbl_return, dtm_date, dtm_time, dbl_volume, dbl_vol_change_rate)"
						+ " VALUES (?,?,?,?,?,?,?,?)"
						+ " ON DUPLICATE KEY UPDATE"
						+ "	 dbl_price=VALUES(dbl_price),"
						+ "	 dbl_change=VALUES(dbl_change),"
						+ "	 dbl_return=VALUES(dbl_return),"
						+ "	 dbl_volume=VALUES(dbl_volume),"
						+ "	 dbl_vol_change_rate=VALUES(dbl_vol_change_rate)")) {

			for (AssetPriceInfo price : prices) {
				final Integer assetId = resolveAssetNameToIdOrAddToFailList(price.assetName, failedResults,
						possiblyGoodResults);

				if (assetId >= 0) {
					pStmt.setInt(1, assetId);
					pStmt.setDouble(2, price.price);
					pStmt.setDouble(3, price.change);
					pStmt.setDouble(4, price.rate);
					pStmt.setDate(5, new java.sql.Date(price.date.getTime()));
					pStmt.setTime(6, new java.sql.Time(price.date.getTime()));
					setDoubleValueOrNull(pStmt, 7, price.volume);
					setDoubleValueOrNull(pStmt, 8, price.volumeChangeRate);

					pStmt.addBatch();
				}
			}

			executeAndProcessResult(pStmt, possiblyGoodResults, failedResults);
		}

		return failedResults;
	}

	/**
	 * Adds dividends records to DB.
	 * 
	 */
	public 	List<String> addBulkDividends(List<AssetDividendInfo> dividends) throws Exception {
		final List<String> failedResults = new ArrayList<>(dividends.size());
		final List<String> possiblyGoodResults = new ArrayList<>(dividends.size());

		try (PreparedStatement pStmt = connection.prepareStatement(
				"INSERT INTO tbl_dividends (fk_assetID, dbl_pay, dtm_date)"
						+ " VALUES (?,?,?)"
						+ " ON DUPLICATE KEY UPDATE"
						+ "	 dbl_pay=VALUES(dbl_pay)")) {

			for (AssetDividendInfo dividend : dividends) {
				final Integer assetId = resolveAssetNameToIdOrAddToFailList(dividend.assetName, failedResults,
						possiblyGoodResults);

				if (assetId >= 0) {
					pStmt.setInt(1, assetId);
					pStmt.setDouble(2, dividend.pay);
					pStmt.setDate(3, new java.sql.Date(dividend.date.getTime()));

					pStmt.addBatch();
				}
			}

			executeAndProcessResult(pStmt, possiblyGoodResults, failedResults);
		}

		return failedResults;
	}

	/**
	 * Adds earnings records to DB.
	 * 
	 */
	public 	List<String> addBulkEarnings(List<AssetEpsInfo> assetsEps) throws Exception {
		final List<String> failedResults = new ArrayList<>(assetsEps.size());
		final List<String> possiblyGoodResults = new ArrayList<>(assetsEps.size());

		try (PreparedStatement pStmt = connection.prepareStatement(
				"INSERT INTO tbl_earnings (fk_assetID, dbl_eps, dtm_date)"
						+ " VALUES (?,?,?)"
						+ " ON DUPLICATE KEY UPDATE"
						+ "	 dbl_eps=VALUES(dbl_eps)")) {

			for (AssetEpsInfo eps : assetsEps) {
				final Integer assetId = resolveAssetNameToIdOrAddToFailList(eps.assetName, failedResults,
						possiblyGoodResults);

				if (assetId >= 0) {
					pStmt.setInt(1, assetId);
					pStmt.setDouble(2, eps.eps);
					pStmt.setDate(3, new java.sql.Date(eps.date.getTime()));

					pStmt.addBatch();
				}
			}

			executeAndProcessResult(pStmt, possiblyGoodResults, failedResults);
		}

		return failedResults;
	}

	/**
	 * Adds EPS records to DB.
	 * 
	 */
	public 	List<String> addBulkEps(List<AssetEpsInfo> assetsEps) throws Exception {
		final List<String> failedResults = new ArrayList<>(assetsEps.size());
		final List<String> possiblyGoodResults = new ArrayList<>(assetsEps.size());

		try (PreparedStatement pStmt = connection.prepareStatement(
				"INSERT INTO tbl_eps (fk_assetID, dbl_eps, dbl_prd_eps, dtm_date)"
						+ " VALUES (?,?,?,?)"
						+ " ON DUPLICATE KEY UPDATE"
						+ "	 dbl_eps=VALUES(dbl_eps),"
						+ "	 dbl_prd_eps=VALUES(dbl_prd_eps)")) {

			for (AssetEpsInfo eps : assetsEps) {
				final Integer assetId = resolveAssetNameToIdOrAddToFailList(eps.assetName, failedResults,
						possiblyGoodResults);

				if (assetId >= 0) {
					pStmt.setInt(1, assetId);
					pStmt.setDouble(2, eps.eps);
					setDoubleValueOrNull(pStmt, 3, eps.epsPredicted);
					pStmt.setDate(4, new java.sql.Date(eps.date.getTime()));
					pStmt.addBatch();
				}
			}

			executeAndProcessResult(pStmt, possiblyGoodResults, failedResults);
		}

		return failedResults;
	}

	/**
	 * Adds non-GAAP EPS records to DB.
	 * 
	 */
	public 	List<String> addBulkNonGaapEps(List<AssetNonGaapEpsInfo> assetsNonGaapEps) throws Exception {
		final List<String> failedResults = new ArrayList<>(assetsNonGaapEps.size());
		final List<String> possiblyGoodResults = new ArrayList<>(assetsNonGaapEps.size());

		try (PreparedStatement pStmt = connection.prepareStatement(
				"INSERT INTO tbl_n_gaap_eps (fk_assetID, dbl_eps, dbl_prd_eps, dtm_date, bln_after_market_close, dbl_revenue, dbl_prd_revenue)"
						+ " VALUES (?,?,?,?,?,?,?)"
						+ " ON DUPLICATE KEY UPDATE"
						+ "	 dbl_eps=VALUES(dbl_eps),"
						+ "	 dbl_prd_eps=VALUES(dbl_prd_eps),"
						+ "	 bln_after_market_close=VALUES(bln_after_market_close),"
						+ "	 dbl_revenue=VALUES(dbl_revenue),"
						+ "	 dbl_prd_revenue=VALUES(dbl_prd_revenue)")) {

			for (AssetNonGaapEpsInfo nonGappEps : assetsNonGaapEps) {
				final Integer assetId = resolveAssetNameToIdOrAddToFailList(nonGappEps.assetName, failedResults,
						possiblyGoodResults);

				if (assetId >= 0) {
					pStmt.setInt(1, assetId);
					pStmt.setDouble(2, nonGappEps.eps);
					setDoubleValueOrNull(pStmt, 3, nonGappEps.epsPredicted);
					pStmt.setDate(4, new java.sql.Date(nonGappEps.date.getTime()));
					pStmt.setBoolean(5, nonGappEps.afterMarketClose);
					setDoubleValueOrNull(pStmt, 6, nonGappEps.revenue);
					setDoubleValueOrNull(pStmt, 7, nonGappEps.revenuePredicted);
					pStmt.addBatch();
				}
			}

			executeAndProcessResult(pStmt, possiblyGoodResults, failedResults);
		}

		return failedResults;
	}

	/**
	 * Adds financial data to DB.
	 * 
	 */
	public List<String> addBulkFinancialInfo(List<AssetFinancialInfo> assetFinancialInfo, boolean overrideExistingData,
			boolean overrideSharesIssuedOnly) throws Exception {
		final List<String> failedResults = new ArrayList<>(assetFinancialInfo.size());
		final List<String> possiblyGoodResults = new ArrayList<>(assetFinancialInfo.size());

		final String sqlCommand = generateSqlForBulkFinancialInfo(overrideExistingData, overrideSharesIssuedOnly);

		try (PreparedStatement pStmt = connection.prepareStatement(sqlCommand)) {

			for (AssetFinancialInfo financialInfo : assetFinancialInfo) {
				possiblyGoodResults.add(financialInfo.assetName);

				pStmt.setString(1, financialInfo.assetName);
				pStmt.setDate(2, new java.sql.Date(financialInfo.date.getTime()));
				setDoubleValueOrNull(pStmt, 3, financialInfo.totalCurrentAssets);
				setDoubleValueOrNull(pStmt, 4, financialInfo.totalCurrentLiabilities);
				setDoubleValueOrNull(pStmt, 5, financialInfo.totalAssets);
				setDoubleValueOrNull(pStmt, 6, financialInfo.totalLiabilities);
				setDoubleValueOrNull(pStmt, 7, financialInfo.totalEquity);
				setDoubleValueOrNull(pStmt, 8, financialInfo.netCashFlowOperating);
				setDoubleValueOrNull(pStmt, 9, financialInfo.capitalExpenditures);
				setDoubleValueOrNull(pStmt, 10, financialInfo.shareIssued);

				pStmt.addBatch();
			}

			executeAndProcessResult(pStmt, possiblyGoodResults, failedResults);
		}

		return failedResults;
	}

	/**
	 * Returns all the financials for the stocks (only!) for a given period.
	 */
	public List<AssetFinancialInfo> getAllStocksFinancialInfo(int yearsBack) throws Exception {
		Preconditions.checkArgument(yearsBack > 0, "yearsBack must be > 0!");

		final List<AssetFinancialInfo> result = new ArrayList<>(2048);

		try (PreparedStatement pStmt = connection.prepareStatement("SELECT vchr_symbol, dtm_date,"
				+ " dbl_total_current_assets, dbl_total_current_liabilities,"
				+ " dbl_total_assets, dbl_total_liabilities,"
				+ " dbl_total_equity, dbl_net_cash_flow_operating,"
				+ " dbl_capital_expenditures, dbl_share_issued"
				+ " from tbl_finances_quarter"
				+ " where dtm_date between (NOW() - INTERVAL ? YEAR) and NOW()")) {
			pStmt.setInt(1, yearsBack);

			try (ResultSet rs = pStmt.executeQuery()) {
				while (rs.next()) {
					result.add(new AssetFinancialInfo(rs.getString(1),
							rs.getDate(2),
							getDoubleOrNull(rs, 3),
							getDoubleOrNull(rs, 4),
							getDoubleOrNull(rs, 5),
							getDoubleOrNull(rs, 6),
							getDoubleOrNull(rs, 7),
							getDoubleOrNull(rs, 8),
							getDoubleOrNull(rs, 9),
							getDoubleOrNull(rs, 10)));
				}
			}
		}

		return Collections.unmodifiableList(result);
	}

	/**
	 * Adds time shift correlation records to DB.
	 * 
	 */
	public 	int[] addBulkShiftCorrelations(List<AssetsCorrelationInfo> assetsShiftCorrelations) throws Exception {
		try (PreparedStatement pStmt = connection.prepareStatement(
				"INSERT INTO tbl_shift_correlations (fk_predictor_assetID, fk_predictand_assetID,"
				+ " int_shift, dbl_correlation,"
				+ " dbl_min_rate_forecast, dbl_max_rate_forecast, dtm_last_common_date,"
				+ " dtm_last_update_date, txt_json)"
					+ " VALUES (?,?,?,?,?,?,?, now(),?)"
					+ " ON DUPLICATE KEY UPDATE"
					+ "	int_shift=VALUES(int_shift),"
					+ "	dbl_correlation=VALUES(dbl_correlation),"
					+ " dbl_min_rate_forecast=VALUES(dbl_min_rate_forecast),"
					+ " dbl_max_rate_forecast=VALUES(dbl_max_rate_forecast),"
					+ " dtm_last_common_date=VALUES(dtm_last_common_date),"
					+ "	txt_json=VALUES(txt_json),"
					+ " dtm_last_update_date=now(),"
					+ " int_continuous_updates=int_continuous_updates + 1")) {

			for (AssetsCorrelationInfo assetsShiftCorrelation : assetsShiftCorrelations) {
				pStmt.setInt(1, assetsShiftCorrelation.predictorId);
				pStmt.setInt(2, assetsShiftCorrelation.predictandId);
				pStmt.setInt(3, assetsShiftCorrelation.bestShift);
				pStmt.setDouble(4, assetsShiftCorrelation.bestCorrelation);
				setDoubleValueOrNull(pStmt, 5, assetsShiftCorrelation.minRateForecast);
				setDoubleValueOrNull(pStmt, 6, assetsShiftCorrelation.maxRateForecast);
				setDdateValueOrNull(pStmt, 7, assetsShiftCorrelation.lastCommonDate);
				pStmt.setString(8, assetsShiftCorrelation.toString());
				pStmt.addBatch();
			}

			return pStmt.executeBatch();
		}
	}

	/**
	 * Adds a new price record to DB.
	 * 
	 */
	public boolean addNewPrice(String assetName, double price, double change, double rate, Date date) throws Exception {
		boolean ret = false;

		try (CallableStatement cStmt = connection.prepareCall("{call usp_addPrice(?,?,?,?,?,?,?)}")) {

			cStmt.setString(1, assetName);
			cStmt.setDouble(2, price);
			cStmt.setDouble(3, change);
			cStmt.setDouble(4, rate);
			cStmt.setDate(5, new java.sql.Date(date.getTime()));
			cStmt.setTime(6, new java.sql.Time(date.getTime()));
			cStmt.registerOutParameter(7, Types.INTEGER);

			cStmt.execute();
			int result = cStmt.getInt(7);

			if (result >= 0) {
				ret = true;
			}
		}

		return ret;
	}

	/**
	 * Adds new 2 assets portfolio record with associated statistics.
	 * 
	 */
	public int[] addNew2AssetsPortfolioInfo(List<PortfolioStatistics> results) throws Exception {
		try (PreparedStatement pStmt = connection.prepareStatement(
				"INSERT INTO tbl_correlations (fk_asset1ID, fk_asset2ID, dbl_covariance, dbl_correlation, dbl_weight1, dbl_weight2, dbl_portret, dbl_portvar)"
						+ " VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
						+ " ON DUPLICATE KEY UPDATE"
						+ "	 dbl_covariance=VALUES(dbl_covariance),"
						+ "	 dbl_correlation=VALUES(dbl_correlation),"
						+ "	 dbl_weight1=VALUES(dbl_weight1),"
						+ "	 dbl_weight2=VALUES(dbl_weight2),"
						+ "	 dbl_portret=VALUES(dbl_portret),"
						+ "	 dbl_portvar=VALUES(dbl_portvar)")) {

			for (PortfolioStatistics result : results) {
				pStmt.setInt(1, result.assetIds.get(0));
				pStmt.setInt(2, result.assetIds.get(1));
				pStmt.setDouble(3, result.covarianceMatrix[0][1]);
				pStmt.setDouble(4, result.correlationMatrix[0][1]);
				pStmt.setDouble(5, result.portflioOptimalResults.portfolioWeights[0]);
				pStmt.setDouble(6, result.portflioOptimalResults.portfolioWeights[1]);
				pStmt.setDouble(7, result.portflioOptimalResults.portfolioReturn);
				pStmt.setDouble(8, result.portflioOptimalResults.porfolioVariance);

				pStmt.addBatch();
			}

			return pStmt.executeBatch();
		}
	}

	/**
	 * Returns all the daily rates for all the assets. Key is the assetId. Value is
	 * a map where key is the date and value is rate on that date.
	 */
	public Map<Integer, Map<String, Double>> getAllDailyRates(int yearsBack, boolean includeDeletedAssets)
			throws Exception {
		Preconditions.checkArgument(yearsBack > 0, "yearsBack must be > 0!");

		final String sqlCommand = String.format(
				"select p.fk_assetID, p.dtm_date, p.dbl_return"
						+ " from tbl_prices p, tbl_assets a"
						+ " where a.int_assetID = p.fk_assetID"
						+ " AND p.dtm_date between (NOW() - INTERVAL ? YEAR) and NOW()"
						+ "%s",
				includeDeletedAssets ? "" : " AND a.bln_deleted=0");

		final Map<Integer, Map<String, Double>> storage = new HashMap<>();

		try (PreparedStatement pStmt = connection.prepareStatement(sqlCommand)) {
			pStmt.setInt(1, yearsBack);

			try (ResultSet rs = pStmt.executeQuery()) {
				while (rs.next()) {
					addResultToStorage(storage, rs);
				}
			}
		}

		return Collections.unmodifiableMap(storage);
	}

	/**
	 * Returns all custom portfolios. Key is the portfolioId. Value is portfolio
	 * composition, json array of int's.
	 */
	public Map<Integer, String> getAllCustomPortfolios() throws Exception {
		final Map<Integer, String> portfolios = new HashMap<>();

		try (Statement stmt = connection.createStatement();
				ResultSet rs = stmt
						.executeQuery("select int_portfolioID, txt_json_composition from tbl_custom_portfolios")) {
			while (rs.next()) {
				portfolios.put(rs.getInt(1), rs.getString(2));
			}

		}

		return Collections.unmodifiableMap(portfolios);
	}

	/**
	 * Returns all custom end-of-quarter regimes by asset. Key is the asset name.
	 * Value is regime number, either 1, 2 or 3.
	 */
	public Map<String, Integer> getAllEndOfQuarterRegimesByAsset() throws Exception {
		final Map<String, Integer> endOfQuarterRegimesByAsset = new HashMap<>();

		try (Statement stmt = connection.createStatement();
				ResultSet rs = stmt.executeQuery(
						"select vchr_symbol, int_end_of_quarter_regime"
						+ " from tbl_stocks where"
						+ " int_end_of_quarter_regime is not null")) {
			while (rs.next()) {
				endOfQuarterRegimesByAsset.put(rs.getString(1), rs.getInt(2));
			}

		}

		return Collections.unmodifiableMap(endOfQuarterRegimesByAsset);
	}

	/**
	 * Adds optimal custom portfolio results to DB.
	 * 
	 */
	public int[] addBulkCustomPortfolioOptimalResults(List<PortflioOptimalResults> results) throws Exception {
		try (PreparedStatement pStmt = connection.prepareStatement(
				"INSERT INTO tbl_custom_portfolios_data (fk_portfolioID, dtm_date, txt_json_stats)"
						+ " VALUES (?, now(), ?)"
						+ " ON DUPLICATE KEY UPDATE"
						+ "	 txt_json_stats=VALUES(txt_json_stats)")) {

			for (PortflioOptimalResults result : results) {
				pStmt.setInt(1, result.portfolioId);
				pStmt.setString(2, result.toString());

				pStmt.addBatch();
			}

			return pStmt.executeBatch();
		}
	}

	/**
	 * Returns all the prices for the stocks (only!) for a given period.
	 */
	public List<AssetPriceInfo> getAllStocksPriceInfo(int yearsBack) throws Exception {
		Preconditions.checkArgument(yearsBack > 0, "yearsBack must be > 0!");

		final List<AssetPriceInfo> result = new ArrayList<>(2048);

		try (PreparedStatement pStmt = connection.prepareStatement("select a.vchr_symbol, p.dbl_price, p.dbl_change, p.dbl_return,"
				+ " dbl_volume, dbl_vol_change_rate, p.dtm_date"
				+ " from tbl_prices p, tbl_assets a"
				+ " where p.fk_assetID = a.int_assetID"
				+ " and a.vchr_symbol is not null"
				+ " and a.vchr_symbol in (select vchr_symbol from tbl_stocks)"
				+ " and p.dtm_date between (NOW() - INTERVAL ? YEAR) and NOW()")) {
			pStmt.setInt(1, yearsBack);

			try (ResultSet rs = pStmt.executeQuery()) {
				while (rs.next()) {
					result.add(new AssetPriceInfo(rs.getString(1),
							rs.getDouble(2),
							rs.getDouble(3),
							rs.getDouble(4),
							getDoubleOrNull(rs, 5),
							getDoubleOrNull(rs, 6),
							rs.getDate(7)
						));
				}
			}
		}

		return Collections.unmodifiableList(result);
	}

	/**
	 * Returns all the dividends for the stocks (only!) for a given period.
	 */
	public List<AssetDividendInfo> getAllStocksDividendInfo(int yearsBack) throws Exception {
		Preconditions.checkArgument(yearsBack > 0, "yearsBack must be > 0!");

		final List<AssetDividendInfo> result = new ArrayList<>(2048);

		try (PreparedStatement pStmt = connection.prepareStatement("select a.vchr_symbol, d.dbl_pay, d.dtm_date"
				+ "	from tbl_dividends d, tbl_assets a"
				+ "	where d.fk_assetID = a.int_assetID"
				+ "	 and a.vchr_symbol is not null"
				+ "	 and a.vchr_symbol in (select vchr_symbol from tbl_stocks)"
				+ "	 and d.dtm_date between (NOW() - INTERVAL ? YEAR) and NOW()")) {
			pStmt.setInt(1, yearsBack);

			try (ResultSet rs = pStmt.executeQuery()) {
				while (rs.next()) {
					result.add(new AssetDividendInfo(rs.getString(1),
							rs.getDouble(2),
							rs.getDate(3)
						));
				}
			}
		}

		return Collections.unmodifiableList(result);
	}

	/**
	 * Returns all the EPS data for the stocks (only!) for a given period. If
	 * 'useSymbol' is true, AssetEpsInfo::assetName is set to the symbol (e.g.
	 * 'MSFT'), otherwise to the assetName (aka human readable name of the asset,
	 * e.g. 'Microsoft').
	 */
	public List<AssetEpsInfo> getAllStocksEpsInfo(int yearsBack, boolean useSymbol) throws Exception {
		Preconditions.checkArgument(yearsBack > 0, "yearsBack must be > 0!");

		final List<AssetEpsInfo> result = new ArrayList<>(2048);

		final String sqlCommand = String.format(
				"select %s, e.dbl_eps, e.dbl_prd_eps, e.int_no_of_analysts, e.dtm_date"
					+ " from tbl_eps e, tbl_assets a"
					+ " where e.fk_assetID = a.int_assetID"
					+ " and a.vchr_symbol is not null"
					+ " and a.vchr_symbol in (select vchr_symbol from tbl_stocks)"
					+ " and e.dtm_date between (NOW() - INTERVAL ? YEAR) and NOW()",
				useSymbol ? "a.vchr_symbol" : "a.vchr_name");

		try (PreparedStatement pStmt = connection.prepareStatement(sqlCommand)) {
			pStmt.setInt(1, yearsBack);

			try (ResultSet rs = pStmt.executeQuery()) {
				while (rs.next()) {
					result.add(new AssetEpsInfo(
							rs.getString(1),
							rs.getDouble(2),
							getDoubleOrNull(rs, 3),
							getIntOrNull(rs, 4),
							rs.getDate(5)
						));
				}
			}
		}

		return Collections.unmodifiableList(result);
	}

	/**
	 * Returns all the non-GAAP EPS data for the stocks (only!) for a given period.
	 */
	public List<AssetNonGaapEpsInfo> getAllStocksNonGaapEpsInfo(int yearsBack) throws Exception {
		Preconditions.checkArgument(yearsBack > 0, "yearsBack must be > 0!");

		final List<AssetNonGaapEpsInfo> result = new ArrayList<>(2048);

		try (PreparedStatement pStmt = connection.prepareStatement("select a.vchr_symbol, e.dbl_eps, e.dbl_prd_eps, e.dtm_date,"
				+ " bln_after_market_close, dbl_revenue, dbl_prd_revenue"
				+ " from tbl_n_gaap_eps e, tbl_assets a"
				+ " where e.fk_assetID = a.int_assetID"
				+ " and a.vchr_symbol is not null"
				+ " and a.vchr_symbol in (select vchr_symbol from tbl_stocks)"
				+ " and e.dtm_date between (NOW() - INTERVAL ? YEAR) and NOW()")) {
			pStmt.setInt(1, yearsBack);

			try (ResultSet rs = pStmt.executeQuery()) {
				while (rs.next()) {
					result.add(new 	AssetNonGaapEpsInfo(rs.getString(1),
							rs.getDouble(2),
							getDoubleOrNull(rs, 3),
							rs.getBoolean(5),
							getDoubleOrNull(rs, 6),
							getDoubleOrNull(rs, 7),
							rs.getDate(4)));
				}
			}
		}

		return Collections.unmodifiableList(result);
	}

	/**
	 * Returns all the stocks (only!). Not every asset is a stock! First integer is
	 * the index of the sector. Second integer is the index of the industry.
	 */
	public List<Pair<String, Pair<Integer, Integer>>> getAllStocks() throws Exception {
		final List<Pair<String, Pair<Integer, Integer>>> result = new ArrayList<>(2048);

		try (Statement stmt = connection.createStatement();
				ResultSet rs = stmt.executeQuery("select vchr_symbol,fk_sectorID,fk_industryID from tbl_stocks")) {
			while (rs.next()) {
				result.add(new Pair<>(rs.getString(1),
						new Pair<>(rs.getInt(2),
								rs.getInt(3))));
			}

		}

		return Collections.unmodifiableList(result);
	}

	/**
	 * Returns F-Score data for the stocks (only!) for a given period.
	 */
	public Map<String, NavigableMap<Date, Double>> getAllStockFScore(int yearsBack) throws Exception {
		Preconditions.checkArgument(yearsBack > 0, "yearsBack must be > 0!");

		final Map<String, NavigableMap<Date, Double>> storage = new HashMap<>();

		try (PreparedStatement pStmt = connection.prepareStatement("select vchr_symbol, dtm_date, dbl_fscore"
				+ " from tbl_fscores"
				+ " where dtm_date between (NOW() - INTERVAL ? YEAR) and NOW()")) {
			pStmt.setInt(1, yearsBack);

			try (ResultSet rs = pStmt.executeQuery()) {
				while (rs.next()) {
					final String symbol = rs.getString(1);
					final Date date = rs.getDate(2);
					final double fscore = rs.getDouble(3);

					final Map<Date, Double> row = storage.computeIfAbsent(symbol, key -> new TreeMap<>());
					row.put(date, fscore);
				}
			}
		}

		return Collections.unmodifiableMap(storage);
	}

	@VisibleForTesting
	static String generateSqlForBulkFinancialInfo(boolean overrideExistingData, boolean overrideSharesIssuedOnly) {
		return "INSERT INTO tbl_finances_quarter (vchr_symbol,dtm_date,"
				+ "dbl_total_current_assets,dbl_total_current_liabilities,"
				+ "dbl_total_assets,dbl_total_liabilities,"
				+ "dbl_total_equity,"
				+ "dbl_net_cash_flow_operating,dbl_capital_expenditures,"
				+ "dbl_share_issued)"
				+ " VALUES (?,?,?,?,?,?,?,?,?,?)"
				+ " ON DUPLICATE KEY UPDATE"
				+ " dbl_total_current_assets=%s,".formatted(
						updateCommand("dbl_total_current_assets", overrideExistingData && !overrideSharesIssuedOnly))
				+ " dbl_total_current_liabilities=%s,".formatted(
						updateCommand("dbl_total_current_liabilities", overrideExistingData && !overrideSharesIssuedOnly))
				+ " dbl_total_assets=%s,".formatted(
						updateCommand("dbl_total_assets", overrideExistingData && !overrideSharesIssuedOnly))
				+ " dbl_total_liabilities=%s,".formatted(
						updateCommand("dbl_total_liabilities", overrideExistingData && !overrideSharesIssuedOnly))
				+ " dbl_total_equity=%s,".formatted(
						updateCommand("dbl_total_equity", overrideExistingData && !overrideSharesIssuedOnly))
				+ " dbl_net_cash_flow_operating=%s,".formatted(
						updateCommand("dbl_net_cash_flow_operating", overrideExistingData && !overrideSharesIssuedOnly))
				+ " dbl_capital_expenditures=%s,".formatted(
						updateCommand("dbl_capital_expenditures", overrideExistingData && !overrideSharesIssuedOnly))
				+ " dbl_share_issued=%s".formatted(
						updateCommand("dbl_share_issued", overrideExistingData));
	}

	private final void addResultToStorage(final Map<Integer, Map<String, Double>> storage, ResultSet rs)
			throws SQLException {
		final Integer id = rs.getInt(1);
		final String date = rs.getString(2);
		final Double rate = rs.getDouble(3);

		final Map<String, Double> row = storage.computeIfAbsent(id, key -> new HashMap<>());
		row.put(date, rate);
	}

	private Integer queryDbForAssetIdFromName(String assetName) throws Exception {
		try (PreparedStatement pStmt = connection
				.prepareStatement("SELECT int_assetID FROM tbl_assets WHERE UPPER(vchr_name)=UPPER(?)"
						+ " OR UPPER(vchr_symbol)=UPPER(?)")) {
			pStmt.setString(1, assetName);
			pStmt.setString(2, assetName);

			try (ResultSet rs = pStmt.executeQuery()) {
				while (rs.next()) {
					return rs.getInt(1);
				}
			}
		}

		return -1;
	}

	private static void executeAndProcessResult(PreparedStatement pStmt, final List<String> possiblyGoodResults,
			final List<String> failedResults) throws Exception {
		if (!possiblyGoodResults.isEmpty()) {
			final int[] executionResults = pStmt.executeBatch();

			for (int i = 0; i < executionResults.length; i++) {
				if (executionResults[i] == Statement.EXECUTE_FAILED) {
					failedResults.add(possiblyGoodResults.get(i));
				}
			}
		}
	}

	private Integer resolveAssetNameToIdOrAddToFailList(String assetName, List<String> failedResults,
			List<String> possiblyGoodResults) throws Exception {
		final Integer assetId = resolveAssetNameToId(assetName);

		if (assetId < 0) {
			failedResults.add(assetName);
		} else {
			possiblyGoodResults.add(assetName);
		}

		return assetId;
	}

	private static void setDoubleValueOrNull(PreparedStatement pStmt, int parameterIdex, Double value)
			throws Exception {
		if (value == null) {
			pStmt.setNull(parameterIdex, java.sql.Types.NULL);
		} else {
			pStmt.setDouble(parameterIdex, value);
		}
	}

	private static void setDdateValueOrNull(PreparedStatement pStmt, int parameterIdex, Date value) throws Exception {
		if (value == null) {
			pStmt.setNull(parameterIdex, java.sql.Types.NULL);
		} else {
			pStmt.setDate(parameterIdex, new java.sql.Date(value.getTime()));
		}
	}

	private static Double getDoubleOrNull(ResultSet rs, int parameterIdex) throws Exception {
		final double value = rs.getDouble(parameterIdex);

		if (rs.wasNull()) {
			return null;
		}

		return value;
	}

	private static Integer getIntOrNull(ResultSet rs, int parameterIdex) throws Exception {
		final int value = rs.getInt(parameterIdex);

		if (rs.wasNull()) {
			return null;
		}

		return value;
	}

	private static String updateCommand(String column, boolean overrideExistingData) {
		if (overrideExistingData) {
			return "COALESCE(VALUES(%s), %s)".formatted(column, column);
		}

		return "COALESCE(%s, VALUES(%s))".formatted(column, column);
	}
}
