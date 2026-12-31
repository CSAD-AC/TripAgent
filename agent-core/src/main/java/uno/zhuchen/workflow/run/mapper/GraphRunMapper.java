package uno.zhuchen.workflow.run.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import uno.zhuchen.workflow.run.entity.GraphRunEntity;

@Mapper
public interface GraphRunMapper extends BaseMapper<GraphRunEntity> {

    @Select("SELECT * FROM graph_run WHERE user_id=#{userId} AND idempotency_key=#{key} LIMIT 1")
    GraphRunEntity findByIdempotencyKey(@Param("userId") String userId, @Param("key") String key);
}
