package uno.zhuchen.workflow.run.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import uno.zhuchen.workflow.run.entity.GraphEventEntity;

@Mapper
public interface GraphEventMapper extends BaseMapper<GraphEventEntity> {

    @Select("SELECT COALESCE(MAX(seq), 0) FROM graph_event WHERE run_id=#{runId}")
    long maxSeq(@Param("runId") String runId);
}
