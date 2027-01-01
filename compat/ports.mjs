// Versioned API spelling is isolated here. Generate into build/targets, never edit the
// shared application, warehouse format or order logic when producing another target.
export function adapt(s,v,file,hooks){
  s=s.replaceAll('Minecraft 26.3','Minecraft '+v);
  if(v==='26.3')return s;
  s=s.replaceAll('SwingSource.PREDICTED','SwingSource.CLIENT')
     .replace(/(InteractionHand\.MAIN_HAND),\s*(?:f\.)?mc\.player\.getMainHandItem\(\)\.getInteractAnimation\(\),false/g,'$1')
     .replace('ItemStackTemplate.fromNonEmptyStack(stack,1)','ItemStackTemplate.fromNonEmptyStack(stack.copyWithCount(1))')
     .replace('com.mojang.blaze3d.Blaze3D.openPath','net.minecraft.util.Util.getPlatform().openPath');
  if(v==='26.2')return s;
  s=s.replaceAll('.gui.setScreen(','.setScreen(').replaceAll('.gui.screen()','.screen').replaceAll('.gui.overlay()','.getOverlay()');
  s=s.replace('WorldPresets::createTestWorldDimensions','WorldPresets::createFlatWorldDimensions')
    .replaceAll('Blocks.CARPET.red()','Blocks.RED_CARPET')
    .replaceAll('Items.DYED_SHULKER_BOX.blue()','Items.BLUE_SHULKER_BOX')
    .replaceAll('Items.DYED_SHULKER_BOX.red()','Items.RED_SHULKER_BOX')
    .replaceAll('mc.gameRenderer.mainRenderTarget()','mc.getMainRenderTarget()');
  if(v==='26.1')return s;
  if(v!=='1.21.11')throw Error(v);
  // These string-valued injection selectors do not participate in bytecode remapping.
  if(file.includes('mixin')){
    for(const [name,method] of Object.entries(hooks))s=s.replaceAll('"'+name+'"','"'+method+'"');
    s=s.replace('trySwitchToEffectiveTool(Lnet/minecraft/core/BlockPos;)V','trySwitchToEffectiveTool(Lnet/minecraft/class_2338;)V');
  }
  s=s.replaceAll('GuiGraphicsExtractor','GuiGraphics').replaceAll('extractRenderState(','render(')
    .replaceAll('void extractContents(','void renderContents(')
    .replaceAll('ScreenEvents.afterExtract','ScreenEvents.afterRender')
    .replaceAll('g.centeredText(','g.drawCenteredString(').replace(/\bg\.text\(/g,'g.drawString(')
    .replace(/\bg\.item\(/g,'g.renderItem(').replaceAll('g.outline(','g.renderOutline(')
    .replaceAll('client.keymapping.v1','client.keybinding.v1').replaceAll('KeyMappingHelper','KeyBindingHelper')
    .replaceAll('registerKeyMapping(','registerKeyBinding(')
    .replaceAll('handleContainerInput(','handleInventoryMouseClick(').replaceAll('ContainerInput','ClickType')
    .replace(/\.send(Overlay|System)Message\((Component.literal\(.*\))\);/g,(_,where,msg)=>'.displayClientMessage('+msg+','+(where==='Overlay')+');')
    .replace('nonEmptyItemCopyStream()','nonEmptyStream().map(ItemStack::copy)')
    .replace('rem.convertInto().create()','rem.convertInto().copy()');
  // On 1.21.11 a missing remainder is EMPTY. Preserve component-sensitive counts.
  s=s.replaceAll('import net.minecraft.world.item.ItemStackTemplate;','')
    .replaceAll('net.minecraft.world.item.ItemStackTemplate','CraftBalance.StackKey')
    .replaceAll('ItemStackTemplate','CraftBalance.StackKey')
    .replace('return CraftBalance.StackKey.fromNonEmptyStack(stack.copyWithCount(1));','return new StackKey(stack.copyWithCount(1));')
    .replace('final class CraftBalance {',[
      'final class CraftBalance {',
      '    record StackKey(ItemStack stack) {',
      '        public int hashCode(){return ItemStack.hashItemAndComponents(stack);}',
      '        public boolean equals(Object obj){return obj instanceof StackKey k && Slots.same(stack,k.stack);}',
      '        ItemStack create(){return stack.copy();}',
      '    }'].join('\n'))
    .replace('if (rem!=null) expected.merge(rem.withCount(1),n*rem.count()', 'if (!rem.isEmpty()) expected.merge(key(rem),n*rem.getCount()')
    .replace(/(\w+)\.getItem\(\)\.getCraftingRemainder\(\)!=null/g,'!$1.getItem().getCraftingRemainder().isEmpty()')
    .replace('remainder!=null && !put(remainder.create(),remainder.count()', '!remainder.isEmpty() && !put(remainder.copy(),remainder.getCount()');
  return s.replace('mc.disconnectWithSavingScreen();','mc.disconnectFromWorld(net.minecraft.client.multiplayer.ClientLevel.DEFAULT_QUIT_MESSAGE);')
    .replace('new LevelSettings.DifficultySettings(meal()?Difficulty.NORMAL:Difficulty.PEACEFUL,false,false),true,WorldDataConfiguration.DEFAULT',
       'false,meal()?Difficulty.NORMAL:Difficulty.PEACEFUL,true,new net.minecraft.world.level.gamerules.GameRules(net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS),WorldDataConfiguration.DEFAULT');
}
