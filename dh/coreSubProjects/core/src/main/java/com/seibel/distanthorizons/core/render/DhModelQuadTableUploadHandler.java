package com.seibel.distanthorizons.core.render;

import com.seibel.distanthorizons.api.interfaces.render.renderDef.IDhApiModelTable;
import com.seibel.distanthorizons.core.dataObjects.render.textures.DhModelQuadTable;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.PhantomArrayListCheckout;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.PhantomArrayListPool;

import java.nio.ByteBuffer;

public class DhModelQuadTableUploadHandler
{
	/** how many entries the table starts with and grows by */
	protected static final int ALLOCATION_ENTRY_COUNT = 4096;
	
	protected static final PhantomArrayListPool ARRAY_LIST_POOL = new PhantomArrayListPool("ModelQuadTable");
	
	
	protected int allocatedEntryCount = 0;
	
	protected boolean tableCreated = false;
	
	protected final IDhApiModelTable modelTableWrapper;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region constructor
	
	public DhModelQuadTableUploadHandler(IDhApiModelTable modelTableWrapper)
	{ this.modelTableWrapper = modelTableWrapper; }
	
	//end region constructor
	
	
	
	//===========//
	// uploading //
	//===========//
	//region uploading
	
	/** Uploads any newly added entries to the GPU */
	public void uploadPendingEntries()
	{
		// make sure the table exists so it can be bound during rendering
		if (!this.tableCreated)
		{
			this.tableCreated = true;
			this.growTable(1);
		}
		
		DhModelQuadTable.PendingEntries pendingEntries;
		// nothing can be added in between
		synchronized (DhModelQuadTable.INSTANCE)
		{
			int entryCount = DhModelQuadTable.INSTANCE.getEntryCount();
			if (entryCount > this.allocatedEntryCount)
			{
				this.growTable(entryCount);
			}
			
			pendingEntries = DhModelQuadTable.INSTANCE.getAndClearPendingUploadEntries();
		}
		if (pendingEntries == null)
		{
			return;
		}
		
		try (PhantomArrayListCheckout checkout = ARRAY_LIST_POOL.checkoutByteBuffers(1))
		{
			ByteBuffer entryBuffer = checkout.getByteBuffer(0, pendingEntries.words.length * Integer.BYTES);
			entryBuffer.clear();
			for (int word : pendingEntries.words)
			{
				entryBuffer.putInt(word);
			}
			entryBuffer.flip();
			
			int entryCount = pendingEntries.words.length / DhModelQuadTable.WORDS_PER_ENTRY;
			
			this.modelTableWrapper.writeEntries(entryBuffer, pendingEntries.firstEntryIndex, entryCount);
		}
	}
	private void growTable(int minEntryCount)
	{
		int newEntryCount = Math.max(this.allocatedEntryCount, ALLOCATION_ENTRY_COUNT);
		while (newEntryCount < minEntryCount)
		{
			newEntryCount *= 2;
		}
		
		this.modelTableWrapper.tryCreateOrResize(newEntryCount);
		this.allocatedEntryCount = newEntryCount;
		// all entries need to be re-uploaded into the new table
		DhModelQuadTable.INSTANCE.resetPendingUploads();
	}
	
	//endregion uploading
	
	
	
}
