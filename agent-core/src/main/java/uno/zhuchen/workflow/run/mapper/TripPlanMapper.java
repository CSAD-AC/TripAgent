package uno.zhuchen.workflow.run.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import uno.zhuchen.workflow.run.entity.TripPlanEntity;

@Mapper
public interface TripPlanMapper extends BaseMapper<TripPlanEntity> {

    @Select("SELECT * FROM trip_plan WHERE id = #{planId} FOR UPDATE")
    TripPlanEntity selectForUpdate(@Param("planId") String planId);
}
