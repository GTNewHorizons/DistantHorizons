package com.seibel.distanthorizons.core.util;

public class FormatUtil
{
	private static final long SECONDS_PER_YEAR = 365L * 24L * 60L * 60L;
	
	/** largest to smallest, must line up with  */
	private static final FormatUnit[] FORMAT_UNITS = 
		{
			new FormatUnit(SECONDS_PER_YEAR, "Y"),
			new FormatUnit(SECONDS_PER_YEAR / 12L, "M"),
			new FormatUnit(24L * 60L * 60L, "D"),
			new FormatUnit(60L * 60L, "h"),
			new FormatUnit(60L, "m"),
			new FormatUnit(1L, "s"),
		};
	
	
	
	//================//
	// ETA formatting //
	//================//
	//region ETA formatting
	
	/** @see FormatUtil#formatSecEta(long) */
	public static String formatMsEta(long milliseconds) { return formatSecEta(milliseconds / 1_000L); }
	
	/**
	 * Formats the duration like: <code>1Y 11M 30D 13h 58m 47s</code> <br>
	 * (years, months, days, hours, minutes, seconds) <br><br>
	 * 
	 * Leading zero elements are left out, but everything after the first non-zero element is always shown,
	 * IE 86400 seconds returns "1D 00h 00m 00s". <br>
	 * If the whole duration is zero "0s" is returned. <br>
	 * Negative durations are prefixed with "-". <br><br>
	 */
	public static String formatSecEta(long seconds)
	{
		if (seconds == 0)
		{
			return "0s";
		}
		
		
		StringBuilder strBuilder = new StringBuilder();
		if (seconds < 0)
		{
			// shouldn't happen, but just in case, it'd be funny to show it correctly :P
			strBuilder.append("-");
		}
		
		// format each 
		boolean largerUnitShown = false;
		long remainingSeconds = Math.abs(seconds);
		for (int i = 0; i < FORMAT_UNITS.length; i++)
		{
			FormatUnit format = FORMAT_UNITS[i];
			
			long unitCount = remainingSeconds / format.durationInSeconds;
			remainingSeconds %= format.durationInSeconds;
			
			if (unitCount != 0 
				|| largerUnitShown)
			{
				String unitString;
				if (largerUnitShown)
				{
					// pad to 2 digits for non-first items for consistency
					unitString = String.format("%02d", unitCount);
				}
				else
				{
					unitString = unitCount + "";
				}
				
				
				largerUnitShown = true;
				strBuilder.append(unitString).append(format.unitSuffix).append(" ");
			}
		}
		
		// remove the trailing space
		strBuilder.setLength(strBuilder.length() - 1);
		return strBuilder.toString();
	}
	
	//endregion ETA formatting
	
	
	
	//================//
	// helper classes //
	//================//
	//region helper classes
	
	private static class FormatUnit
	{
		public final long durationInSeconds;
		public final String unitSuffix;
		
		public FormatUnit(long durationInSeconds, String unitSuffix)
		{
			this.durationInSeconds = durationInSeconds;
			this.unitSuffix = unitSuffix;
		}
		
	}
	
	//endregion helper classes
	
	
	
}
