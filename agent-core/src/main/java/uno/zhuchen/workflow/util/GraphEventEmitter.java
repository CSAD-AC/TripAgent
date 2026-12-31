package uno.zhuchen.workflow.util;

import uno.zhuchen.agent.domain.dto.StreamChunk;

/** 一次 Graph 执行的节点事件回调，由节点动作持有。 */
@FunctionalInterface
public interface GraphEventEmitter {

    /**
     * 接收节点事件。并行节点可同时调用，因此实现必须是线程安全的。
     */
    void emit(StreamChunk chunk);
}
