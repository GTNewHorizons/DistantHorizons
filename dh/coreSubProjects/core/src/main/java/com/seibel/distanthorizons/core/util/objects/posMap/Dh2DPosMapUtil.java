package com.seibel.distanthorizons.core.util.objects.posMap;

public class Dh2DPosMapUtil
{
	
	//===================//
	// position encoding //
	//===================//
	//region position encoding
	
	/** X in the low 32 bits and Z in the high 32 bits */
	public static long encode(int blockX, int blockZ) { return (blockX & 0xFFFFFFFFL) | ((blockZ & 0xFFFFFFFFL) << 32); }
	public static int decodeX(long encodedPos) { return (int) encodedPos; }
	public static int decodeZ(long encodedPos) { return (int) (encodedPos >>> 32); }
	
	//endregion position encoding
	
	
}
