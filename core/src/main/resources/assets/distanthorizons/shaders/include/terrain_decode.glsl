// Decodes INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META quad records, see EDhApiTerrainVertexFormat.
// Define DH_RGBA8_FORMATS when the model quad table and record texture are RGBA8.

#ifdef DH_RGBA8_FORMATS
uniform samplerBuffer uModelQuadTable;
#else
uniform usamplerBuffer uModelQuadTable;
#endif

uniform sampler2D uQuadRecords;

// the same as LodQuadBuilder.RECORD_TEXTURE_WIDTH
const int DH_QUAD_RECORD_TEXTURE_WIDTH = 1024;

vec4 dh_fetchRecordTexel(int texelIndex)
{
	return texelFetch(uQuadRecords, ivec2(texelIndex % DH_QUAD_RECORD_TEXTURE_WIDTH, texelIndex / DH_QUAD_RECORD_TEXTURE_WIDTH), 0);
}

// direction and flag bits of a record, see LodQuadBuilder
const uint DH_RECORD_DIRECTION_MASK = 7u;
const uint DH_RECORD_MODEL_FLAG = 8u;
const uint DH_RECORD_MODEL_UV_FLAG = 16u;
// the detail level is stored in the last word, see LodQuadBuilder for more info
const uint DH_RECORD_DETAIL_LEVEL_SHIFT = 16u;
// model records store their height minus 1
const uint DH_RECORD_MODEL_HEIGHT_SHIFT = 24u;
// flag bit of the per-vertex formats, see EDhApiTerrainVertexFormat
const uint DH_MODEL_UV_FLAG = 1u;

// each direction's corners, the same as LodQuadBuilder.DIRECTION_VERTEX_IBO_QUAD
const ivec2 DH_DIRECTION_CORNERS[24] = ivec2[24](
	ivec2(1, 0), ivec2(1, 1), ivec2(0, 1), ivec2(0, 0), // down
	ivec2(0, 0), ivec2(0, 1), ivec2(1, 1), ivec2(1, 0), // up
	ivec2(0, 0), ivec2(0, 1), ivec2(1, 1), ivec2(1, 0), // north
	ivec2(1, 0), ivec2(1, 1), ivec2(0, 1), ivec2(0, 0), // south
	ivec2(0, 0), ivec2(1, 0), ivec2(1, 1), ivec2(0, 1), // west
	ivec2(0, 1), ivec2(1, 1), ivec2(1, 0), ivec2(0, 0)  // east
);

/** The values one vertex of the per-vertex formats holds */
struct DhVertex
{
	// in blocks
	vec3 position;
	// light and micro offset bits
	uint meta;
	vec4 color;
	uint material;
	uint normalIndex;
	uint textureTileId;
	uint flags;
	vec2 modelUv;
	uint packedNormal;
	uint blockId;
};

uint dh_unpackRgba8Word(vec4 texel)
{
	uvec4 bytes = uvec4(round(texel * 255.0));
	return bytes.x | (bytes.y << 8u) | (bytes.z << 16u) | (bytes.w << 24u);
}

/** 2 words of an RGBA16 texel */
uvec2 dh_unpackRgba16Words(vec4 texel)
{
	uvec4 halves = uvec4(round(texel * 65535.0));
	return uvec2(halves.x | (halves.y << 16u), halves.z | (halves.w << 16u));
}

/** words 0-3 and 4-7 of a record */
void dh_readRecord(int recordIndex, out uvec4 firstWords, out uvec4 lastWords)
{
#ifdef DH_RGBA8_FORMATS
	int firstTexel = recordIndex * 8;
	for (int i = 0; i < 4; i++)
	{
		firstWords[i] = dh_unpackRgba8Word(dh_fetchRecordTexel(firstTexel + i));
		lastWords[i] = dh_unpackRgba8Word(dh_fetchRecordTexel(firstTexel + 4 + i));
	}
#else
	int firstTexel = recordIndex * 4;
	firstWords = uvec4(dh_unpackRgba16Words(dh_fetchRecordTexel(firstTexel)), dh_unpackRgba16Words(dh_fetchRecordTexel(firstTexel + 1)));
	lastWords = uvec4(dh_unpackRgba16Words(dh_fetchRecordTexel(firstTexel + 2)), dh_unpackRgba16Words(dh_fetchRecordTexel(firstTexel + 3)));
#endif
}

/** one corner's 4 words of a model quad table entry */
uvec4 dh_readModelCorner(int entryIndex, int corner)
{
	int texelIndex = entryIndex * 4 + corner;
#ifdef DH_RGBA8_FORMATS
	uvec4 words;
	for (int i = 0; i < 4; i++)
	{
		words[i] = dh_unpackRgba8Word(texelFetch(uModelQuadTable, texelIndex * 4 + i));
	}
	return words;
#else
	return texelFetch(uModelQuadTable, texelIndex);
#endif
}

vec4 dh_unpackColor(uint word)
{
	return vec4(word & 0xFFu, (word >> 8u) & 0xFFu, (word >> 16u) & 0xFFu, word >> 24u) / 255.0;
}

/** one axis' 2 micro offset bits */
uint dh_microOffsetBits(int offset, uint shift)
{
	return (offset == 0) ? 0u : ((offset > 0 ? 1u : 3u) << shift);
}

/** the same as FluidSurfaceUtil.getDropAt */
int dh_getWaterSurface256(uint cornerDrops, vec2 xz)
{
	float northWest = float(cornerDrops & 0xFFu);
	float northEast = float((cornerDrops >> 8u) & 0xFFu);
	float southWest = float((cornerDrops >> 16u) & 0xFFu);
	float southEast = float(cornerDrops >> 24u);
	float north = northWest + ((northEast - northWest) * xz.x);
	float south = southWest + ((southEast - southWest) * xz.x);
	float drop = north + ((south - north) * xz.y);
	// rounds halves up like Math.round
	return int(floor(256.0 - drop + 0.5));
}

DhVertex dh_decodeVertex(int vertexIndex)
{
	int corner = vertexIndex & 3;
	uvec4 firstWords;
	uvec4 lastWords;
	dh_readRecord(vertexIndex >> 2, firstWords, lastWords);

	uint directionAndFlags = (lastWords.w >> 8u) & 0xFFu;
	uint direction = directionAndFlags & DH_RECORD_DIRECTION_MASK;
	vec3 blockPos = vec3(firstWords.x & 0xFFFFu, firstWords.x >> 16u, firstWords.y & 0xFFFFu);

	DhVertex vertex;
	vertex.material = lastWords.z >> 24u;
	vertex.normalIndex = direction;
	vertex.textureTileId = firstWords.y >> 16u;
	vertex.flags = 0u;
	vertex.modelUv = vec2(0.0);
	vertex.packedNormal = 0u;
	vertex.blockId = lastWords.z & 0xFFFFFFu;

	// horizontal positions and widths are in LOD column units,
	// vertical positions and heights are in blocks
	uint detailLevel = (lastWords.w >> DH_RECORD_DETAIL_LEVEL_SHIFT) & 0xFFu;
	float columnBlockWidth = float(1u << detailLevel);
	vec3 columnToBlockScale = vec3(columnBlockWidth, 1.0, columnBlockWidth);

	if ((directionAndFlags & DH_RECORD_MODEL_FLAG) != 0u)
	{
		uvec4 cornerWords = dh_readModelCorner(int(firstWords.z), corner);
		// corner plus plant offset, signed 256ths of a block
		ivec3 corner256 = ivec3(int(cornerWords.x << 16u) >> 16, int(cornerWords.x) >> 16, int(cornerWords.y << 16u) >> 16)
			+ ivec3(int(lastWords.x << 22u) >> 22, int(lastWords.x << 12u) >> 22, int(lastWords.x << 2u) >> 22);
		// stretch the model to fill its space
		float modelHeight = float((lastWords.w >> DH_RECORD_MODEL_HEIGHT_SHIFT) + 1u);
		vec3 modelCorner = (vec3(corner256) / 256.0) * vec3(columnBlockWidth, modelHeight, columnBlockWidth);
		// nothing sticks out above lowered water
		if (lastWords.y != 0u)
		{
			float topBlockSurface = float(dh_getWaterSurface256(lastWords.y, vec2(corner256.xz) / 256.0)) / 256.0;
			modelCorner.y = min(modelCorner.y, modelHeight - 1.0 + topBlockSurface);
		}

		vertex.position = (blockPos * columnToBlockScale) + modelCorner;
		vertex.meta = lastWords.w & 0xFFu;
		vertex.color = dh_unpackColor(firstWords.w);
		vertex.flags = DH_MODEL_UV_FLAG;
		vertex.modelUv = vec2((cornerWords.y >> 16u) & 0xFFu, cornerWords.y >> 24u) / 255.0;
		vertex.packedNormal = cornerWords.z & 0xFFFFu;
		return vertex;
	}

	// box face corner, the same as LodQuadBuilder.putQuad
	ivec2 cornerBase = DH_DIRECTION_CORNERS[int(direction) * 4 + corner];
	float widthEastWest = float(firstWords.z & 0xFFFFu);
	float widthNorthSouthOrHeight = float(firstWords.z >> 16u);
	vec3 cornerOffset;
	ivec3 microOffset;
	if (direction >= 4u)
	{
		// west and east, ZY
		cornerOffset = vec3(0.0, float(cornerBase.y) * widthNorthSouthOrHeight, float(cornerBase.x) * widthEastWest);
		microOffset = ivec3(0, cornerBase.y * 2 - 1, cornerBase.x * 2 - 1);
	}
	else if (direction <= 1u)
	{
		// up and down, XZ
		cornerOffset = vec3(float(cornerBase.x) * widthEastWest, 0.0, float(cornerBase.y) * widthNorthSouthOrHeight);
		microOffset = ivec3(cornerBase.x * 2 - 1, 0, cornerBase.y * 2 - 1);
	}
	else
	{
		// north and south, XY
		cornerOffset = vec3(float(cornerBase.x) * widthEastWest, float(cornerBase.y) * widthNorthSouthOrHeight, 0.0);
		microOffset = ivec3(cornerBase.x * 2 - 1, cornerBase.y * 2 - 1, 0);
	}

	// lowered fluid corners, in 256ths of a block
	uint cornerDrop = (lastWords.y >> (8u * uint(corner))) & 0xFFu;
	vertex.position = ((blockPos + cornerOffset) * columnToBlockScale) - vec3(0.0, float(cornerDrop) / 256.0, 0.0);

	uint microBits = dh_microOffsetBits(microOffset.x, 0u) | dh_microOffsetBits(microOffset.y, 2u) | dh_microOffsetBits(microOffset.z, 4u);
	vertex.meta = (lastWords.w & 0xFFu) | (microBits << 8u);

	vertex.color = dh_unpackColor((cornerBase.y == 0) ? lastWords.x : firstWords.w);

	if ((directionAndFlags & DH_RECORD_MODEL_UV_FLAG) != 0u)
	{
		// the same orientation as LodQuadBuilder's model uvs
		bool flipU = (direction == 2u || direction == 5u);
		bool isTop = (direction > 1u && cornerBase.y == 1);
		vertex.flags = DH_MODEL_UV_FLAG;
		vertex.modelUv = vec2(((cornerBase.x == 1) != flipU) ? 1.0 : 0.0, isTop ? 0.0 : 1.0);
	}

	return vertex;
}
