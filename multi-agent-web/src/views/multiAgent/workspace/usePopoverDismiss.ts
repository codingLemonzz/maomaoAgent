import { onBeforeUnmount, onMounted, type Ref } from 'vue';
/** 弹层和触发按钮共用锚点，统一处理点外与键盘关闭，卸载时清理监听。 */
export function usePopoverDismiss(
  anchor: Ref<HTMLElement | undefined>,
  close: () => void,
  content?: Ref<HTMLElement | undefined>
) {
  const outside = (event: Event) => {
    if (!anchor.value?.contains(event.target as Node) && !content?.value?.contains(event.target as Node)) close();
  };
  const escape = (event: KeyboardEvent) => {
    if (event.key === 'Escape') close();
  };
  onMounted(() => {
    document.addEventListener('pointerdown', outside);
    document.addEventListener('keydown', escape);
  });
  onBeforeUnmount(() => {
    document.removeEventListener('pointerdown', outside);
    document.removeEventListener('keydown', escape);
  });
}
