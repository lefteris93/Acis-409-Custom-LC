package net.sf.l2j.gameserver.handler;

import net.sf.l2j.gameserver.model.item.kind.EtcItem;
import net.sf.l2j.gameserver.stackableLSBOG.LifeStoneBookHandler;



public class ItemHandler extends AbstractHandler<Integer, IItemHandler>
{
	protected ItemHandler()
	{
		super(IItemHandler.class, "itemhandlers");
		
		registerHandler(new LifeStoneBookHandler()); // Register stackable LS & BOG support

	}
	
	@Override
	protected void registerHandler(IItemHandler handler)
	{
		_entries.put(handler.getClass().getSimpleName().intern().hashCode(), handler);
	}
	
	@Override
	public IItemHandler getHandler(Object key)
	{
		if (!(key instanceof EtcItem etcItem) || etcItem.getHandlerName() == null)
			return null;
		
		return super.getHandler(etcItem.getHandlerName().hashCode());
	}
	
	public static ItemHandler getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static class SingletonHolder
	{
		protected static final ItemHandler INSTANCE = new ItemHandler();
	}
}