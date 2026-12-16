package org.rty.portfolio.engine.impl.dbtask.load;

import java.util.List;
import java.util.Map;

import org.rty.portfolio.core.AssetFinancialInfo;
import org.rty.portfolio.core.utils.ToAssetFinancialInfoEntityConvertor;
import org.rty.portfolio.db.DbConnection;
import org.rty.portfolio.db.DbManager;

/**
 * A general purpose CSV loader for financial data (balance sheet, cash flow,
 * etc).
 *
 */
public class LoadAssetFinancialInfoToDbTask extends GenericLoadToDbTask<AssetFinancialInfo> {
	private static final int NO_OF_COLUMNS = 9;

	private ToAssetFinancialInfoEntityConvertor convertor;
	private boolean overrideExistingData;
	private boolean overrideSharesIssuedOnly;

	public LoadAssetFinancialInfoToDbTask(DbManager dbManager) throws Exception {
		super(dbManager, NO_OF_COLUMNS, true);
	}

	@Override
	public void execute(Map<String, String> parameters) throws Exception {
		final DbConnection connection = dbManager.get();
		final Map<String, Integer> endOfQuarterRegimesByAsset = connection.getAllEndOfQuarterRegimesByAsset();
		connection.close();

		convertor = new ToAssetFinancialInfoEntityConvertor(isTrue(parameters, INPUT_DIV_BY_1000_PARAM),
				endOfQuarterRegimesByAsset);
		overrideExistingData = isTrue(parameters, OVERRIDE_EXISTING_DATA);
		overrideSharesIssuedOnly = isTrue(parameters, OVERRIDE_SHARES_ISSUED_ONLY);

		super.execute(parameters);
	}

	@Override
	protected List<String> saveResults(List<AssetFinancialInfo> dataToAdd, DbConnection connection) throws Exception {
		return connection.addBulkFinancialInfo(dataToAdd, overrideExistingData, overrideSharesIssuedOnly);
	}

	@Override
	protected AssetFinancialInfo toEntity(String assetName, String[] line) {
		return convertor.toEntity(assetName, line);
	}

	@Override
	protected void announceHeaders(String inputFile, String[] headerLine) {
		convertor.updateHeadersFrom(inputFile, headerLine);
	}

	@Override
	protected String assetNameFrom(String[] line) {
		return convertor.assetNameFrom(line);
	}
}
